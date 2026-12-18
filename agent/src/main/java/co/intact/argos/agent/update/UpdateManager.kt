package co.intact.argos.agent.update

import android.content.Context
import androidx.core.content.edit
import co.intact.argos.agent.audit.AuditResult
import co.intact.argos.protocol.Policy
import co.intact.argos.protocol.ReleaseManifest
import co.intact.argos.protocol.SignedDocument
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/** Lo que dice un APK ya descargado, leído del archivo y no del servidor. */
data class ApkInfo(
    val packageName: String,
    val versionCode: Long,
    /** SHA-256 del certificado de firma, hex en mayúsculas; null si no está firmado o hay más de uno. */
    val signingCertSha256: String?,
)

fun interface ApkInspector {
    fun inspect(file: File): ApkInfo?
}

fun interface ApkInstaller {
    /** Instala en silencio; bloquea hasta saber el resultado. null = quedó bien, si no, el motivo. */
    fun install(file: File): String?
}

/** Intentos fallidos por versión, para no reintentar sin fin (§9.3.4). */
interface UpdateStore {
    fun attempts(key: String): Int

    fun nextTryAt(key: String): Long

    fun recordFailure(
        key: String,
        nextTryAt: Long,
    )

    fun clear(key: String)

    /** Versión que se estaba instalando cuando murió el proceso (autoactualización). */
    var installing: String?
}

class PrefsUpdateStore(
    context: Context,
) : UpdateStore {
    private val prefs =
        context.createDeviceProtectedStorageContext().getSharedPreferences("agent_updates", Context.MODE_PRIVATE)

    override fun attempts(key: String) = prefs.getInt("n:$key", 0)

    override fun nextTryAt(key: String) = prefs.getLong("t:$key", 0)

    override fun recordFailure(
        key: String,
        nextTryAt: Long,
    ) = prefs.edit(commit = true) {
        putInt("n:$key", attempts(key) + 1)
        putLong("t:$key", nextTryAt)
    }

    override fun clear(key: String) = prefs.edit(commit = true) { remove("n:$key").remove("t:$key") }

    override var installing: String?
        get() = prefs.getString("installing", null)
        set(value) = prefs.edit(commit = true) { putString("installing", value) }
}

/** Condiciones del equipo en este momento. */
data class DeviceConditions(
    val busy: Boolean,
    val batteryPct: Int,
    val charging: Boolean,
    val metered: Boolean,
)

/**
 * Actualización remota (§9.3). Instala solo lo que cumple todo, en orden: firma del manifiesto, canal, paquete
 * conocido, versión mayor, agente suficiente, grupo de despliegue, ventana horaria (o pedido explícito), equipo
 * libre, batería y red; y después de descargar: hash del archivo, paquete, versión y certificado del propio APK.
 * Bloquea: fuera del hilo principal.
 */
class UpdateManager(
    private val store: UpdateStore,
    private val serverKeys: () -> List<ByteArray>,
    private val policy: () -> Policy,
    private val agentPackage: String,
    private val agentVersionCode: () -> Long,
    private val installedVersionCode: (packageName: String) -> Long?,
    private val deviceId: () -> String?,
    private val conditions: () -> DeviceConditions,
    private val now: () -> Long,
    private val fetchReleases: (channel: String) -> List<String>,
    private val download: (url: String, to: File) -> Unit,
    private val inspector: ApkInspector,
    private val installer: ApkInstaller,
    private val workDir: () -> File,
    private val audit: (detail: String, result: String) -> Unit,
    /** Hay una versión lista que ahora no se puede instalar (se avisa una vez por versión). */
    private val onPending: (packageName: String, versionCode: Long) -> Unit = { _, _ -> },
) {
    private val announced = mutableSetOf<String>()

    sealed interface Outcome {
        data object NothingToDo : Outcome

        data class Skipped(
            val reason: String,
        ) : Outcome

        data class Installed(
            val packageName: String,
            val versionCode: Long,
        ) : Outcome

        data class Failed(
            val reason: String,
        ) : Outcome
    }

    /** Una pasada: busca y, si toca, instala la primera versión que aplica. [explicit] = lo pidió un `CHECK_UPDATE`. */
    @Synchronized
    fun check(explicit: Boolean): Outcome {
        val updates = policy().updates
        val manifests =
            fetchReleases(updates.channel).mapNotNull {
                SignedDocument.verify(serverKeys(), SignedDocument.RELEASE, ReleaseManifest.serializer(), it)
            }
        var skipped: String? = null
        for (manifest in manifests) {
            when (val verdict = evaluate(manifest, updates, explicit)) {
                null -> return install(manifest)
                else -> {
                    if (verdict in WAITING) announce(manifest)
                    if (verdict != NOT_NEWER) skipped = verdict
                }
            }
        }
        return skipped?.let { Outcome.Skipped(it) } ?: Outcome.NothingToDo
    }

    private fun announce(manifest: ReleaseManifest) {
        if (!announced.add(key(manifest))) return
        audit("actualización pendiente ${manifest.packageName} ${manifest.versionCode}", AuditResult.OK)
        onPending(manifest.packageName, manifest.versionCode)
    }

    /** null = hay que instalarla; si no, por qué no. */
    private fun evaluate(
        manifest: ReleaseManifest,
        updates: Policy.Updates,
        explicit: Boolean,
    ): String? {
        val installed = installedVersionCode(manifest.packageName)
        // Solo lo que la política ya reconoce: el agente y las apps permitidas en el kiosco.
        val known = manifest.packageName == agentPackage || manifest.packageName in policy().kiosk.allowedPackages
        return when {
            manifest.channel != updates.channel -> "otro_canal"
            !known -> "paquete_desconocido"
            installed != null && manifest.versionCode <= installed -> NOT_NEWER
            manifest.minAgentVersion > agentVersionCode() -> "agente_muy_viejo"
            !inRollout(manifest.rollout) -> "fuera_del_despliegue"
            store.attempts(key(manifest)) >= MAX_ATTEMPTS -> "demasiados_intentos"
            now() < store.nextTryAt(key(manifest)) -> "espera_entre_intentos"
            !explicit && !inWindow(updates) -> "fuera_de_ventana"
            else -> conditionsProblem(updates)
        }
    }

    private fun conditionsProblem(updates: Policy.Updates): String? {
        val c = conditions()
        return when {
            c.busy -> "app_ocupada"
            c.metered -> "red_medida"
            updates.requireCharging && !c.charging -> "sin_cargador"
            c.batteryPct < updates.minBatteryPct -> "bateria_baja"
            else -> null
        }
    }

    private fun install(manifest: ReleaseManifest): Outcome {
        val key = key(manifest)
        val file = File(workDir(), "${manifest.sha256}.apk")
        try {
            workDir().mkdirs()
            download(manifest.url, file)
            val reason = verify(file, manifest)
            if (reason != null) return failed(manifest, file, reason, retry = false)
            // Si instalar mata este proceso (autoactualización), al volver se sabrá qué pasó.
            store.installing = key
            val problem = installer.install(file)
            store.installing = null
            return if (problem == null) {
                announced.remove(key)
                store.clear(key)
                audit("instalado ${manifest.packageName} ${manifest.versionCode}", AuditResult.OK)
                file.delete()
                Outcome.Installed(manifest.packageName, manifest.versionCode)
            } else {
                failed(manifest, file, "instalador: $problem", retry = true)
            }
        } catch (e: IOException) {
            return failed(manifest, file, "descarga: ${e.message}", retry = true)
        }
    }

    private fun verify(
        file: File,
        manifest: ReleaseManifest,
    ): String? {
        if (sha256(file) != manifest.sha256.lowercase()) return "hash_distinto"
        val info = inspector.inspect(file) ?: return "apk_ilegible"
        return when {
            info.packageName != manifest.packageName -> "paquete_distinto"
            info.versionCode != manifest.versionCode -> "version_distinta"
            info.signingCertSha256 == null || !info.signingCertSha256.equals(manifest.signingCertSha256, ignoreCase = true) ->
                "certificado_distinto"
            else -> null
        }
    }

    private fun failed(
        manifest: ReleaseManifest,
        file: File,
        reason: String,
        retry: Boolean,
    ): Outcome {
        file.delete()
        val key = key(manifest)
        val wait = BASE_BACKOFF_MILLIS shl store.attempts(key).coerceAtMost(MAX_ATTEMPTS)
        // Un archivo que no es el firmado no mejora reintentando: se agota de una vez.
        repeat(if (retry) 1 else MAX_ATTEMPTS - store.attempts(key)) { store.recordFailure(key, now() + wait) }
        audit("no se instaló ${manifest.packageName} ${manifest.versionCode}: $reason", AuditResult.FAILED)
        return Outcome.Failed(reason)
    }

    /** Al arrancar: si se estaba instalando algo y el proceso murió, se resuelve mirando qué versión quedó. */
    @Synchronized
    fun reconcile() {
        val key = store.installing ?: return
        store.installing = null
        val (packageName, code) = key.split(':').let { it[0] to it[1].toLong() }
        if ((installedVersionCode(packageName) ?: 0) >= code) {
            store.clear(key)
            audit("instalado $packageName $code", AuditResult.OK)
        } else {
            store.recordFailure(key, now() + BASE_BACKOFF_MILLIS)
            audit("no se instaló $packageName $code: el proceso terminó sin que quedara", AuditResult.FAILED)
        }
    }

    private fun key(manifest: ReleaseManifest) = "${manifest.packageName}:${manifest.versionCode}"

    private fun inRollout(percent: Int): Boolean {
        val id = deviceId() ?: return false
        val digest = MessageDigest.getInstance("SHA-256").digest(id.toByteArray())
        val bucket = ((digest[0].toInt() and BYTE) shl 8 or (digest[1].toInt() and BYTE)) % PERCENT
        return bucket < percent
    }

    private fun inWindow(updates: Policy.Updates): Boolean {
        val (from, to) = updates.window.split('-').map(LocalTime::parse)
        val time = Instant.ofEpochMilli(now()).atZone(ZoneId.of(updates.timezone)).toLocalTime()
        return if (from <= to) time >= from && time < to else time >= from || time < to
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val MAX_ATTEMPTS = 3
        private const val NOT_NEWER = "no_es_mas_nueva"

        /** Motivos que se resuelven solos con el tiempo: la versión queda esperando. */
        private val WAITING = setOf("fuera_de_ventana", "app_ocupada", "red_medida", "sin_cargador", "bateria_baja")
        private const val BASE_BACKOFF_MILLIS = 60_000L
        private const val PERCENT = 100
        private const val BYTE = 0xFF
        private const val BUFFER = 64 * 1024
    }
}
