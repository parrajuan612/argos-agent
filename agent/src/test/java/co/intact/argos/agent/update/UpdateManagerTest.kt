package co.intact.argos.agent.update

import co.intact.argos.protocol.Ed25519
import co.intact.argos.protocol.Policy
import co.intact.argos.protocol.ReleaseManifest
import co.intact.argos.protocol.SignedDocument
import java.io.File
import java.security.MessageDigest
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UpdateManagerTest {
    @get:Rule val tmp = TemporaryFolder()

    private val server = Ed25519.generate()
    private val cert = "AB".repeat(32)
    private val apkBytes = "apk-nuevo".toByteArray()
    private val sha = MessageDigest.getInstance("SHA-256").digest(apkBytes).joinToString("") { "%02x".format(it) }

    // 02:00 en Bogotá: dentro de la ventana 23:00-04:00.
    private var clock = ZonedDateTime.of(2026, 12, 18, 2, 0, 0, 0, ZoneId.of("America/Bogota")).toInstant().toEpochMilli()
    private var installed = mapOf("com.app" to 1L, "co.intact.argos.agent" to 5L)
    private var conditions = DeviceConditions(busy = false, batteryPct = 80, charging = false, metered = false)
    private var updates = Policy.Updates(channel = "canary")
    private var downloadBytes = apkBytes
    private var info: ApkInfo? = ApkInfo("com.app", 2, cert)
    private var installProblem: String? = null
    private var documents = emptyList<String>()
    private var downloads = 0
    private val installs = mutableListOf<File>()
    private val audit = mutableListOf<String>()
    private val pending = mutableListOf<Pair<String, Long>>()
    private var current: UpdateManager? = null
    private val store =
        object : UpdateStore {
            val failures = mutableMapOf<String, Pair<Int, Long>>()

            override fun attempts(key: String) = failures[key]?.first ?: 0

            override fun nextTryAt(key: String) = failures[key]?.second ?: 0

            override fun recordFailure(
                key: String,
                nextTryAt: Long,
            ) {
                failures[key] = attempts(key) + 1 to nextTryAt
            }

            override fun clear(key: String) {
                failures.remove(key)
            }

            override var installing: String? = null
        }

    private fun manifest(
        pkg: String = "com.app",
        code: Long = 2,
        channel: String = "canary",
        rollout: Int = 100,
        minAgent: Long = 0,
        key: ByteArray = server.privateKey,
        cert: String = this.cert,
        sha: String = this.sha,
    ) = SignedDocument.issue(
        key,
        SignedDocument.RELEASE,
        ReleaseManifest.serializer(),
        ReleaseManifest(channel, pkg, code, "v$code", "/agent/v1/apk/$sha", sha, cert, minAgent, rollout),
    )

    private fun manager() =
        current ?: newManager().also { current = it }

    private fun newManager() =
        UpdateManager(
            store = store,
            serverKeys = { listOf(server.publicKey) },
            policy = { Policy(1, kiosk = Policy.Kiosk("com.app", listOf("com.app")), updates = updates) },
            agentPackage = "co.intact.argos.agent",
            agentVersionCode = { 5 },
            installedVersionCode = { installed[it] },
            deviceId = { "dev-1" },
            conditions = { conditions },
            now = { clock },
            fetchReleases = { documents },
            download = { _, to ->
                downloads++
                to.writeBytes(downloadBytes)
            },
            inspector = { info },
            installer = {
                installs += it
                installProblem
            },
            workDir = { tmp.newFolder() },
            audit = { detail, _ -> audit += detail },
            onPending = { pkg, code -> pending += pkg to code },
        )

    private fun check(explicit: Boolean = false) = manager().check(explicit)

    @Test
    fun instalaLaVersionNuevaCuandoTodoCumple() {
        documents = listOf(manifest())
        assertEquals(UpdateManager.Outcome.Installed("com.app", 2), check())
        assertEquals(1, installs.size)
    }

    @Test
    fun noInstalaConFirmaAjenaOCanalOPaqueteDistintos() {
        documents = listOf(manifest(key = Ed25519.generate().privateKey), manifest(channel = "stable"))
        assertEquals(UpdateManager.Outcome.Skipped("otro_canal"), check())
        documents = listOf(manifest(pkg = "otra.app"))
        assertEquals(UpdateManager.Outcome.Skipped("paquete_desconocido"), check())
        assertEquals(0, downloads)
    }

    @Test
    fun noInstalaVersionIgualOMenor() {
        installed = mapOf("com.app" to 2L)
        documents = listOf(manifest(code = 2))
        assertEquals(UpdateManager.Outcome.NothingToDo, check())
    }

    @Test
    fun rechazaApkConHashOCertificadoOPaqueteDistintos() {
        documents = listOf(manifest())
        downloadBytes = "otro-contenido".toByteArray()
        assertEquals(UpdateManager.Outcome.Failed("hash_distinto"), check())
        assertTrue(installs.isEmpty())

        downloadBytes = apkBytes
        info = ApkInfo("com.app", 2, "CD".repeat(32))
        documents = listOf(manifest(code = 2))
        store.failures.clear()
        assertEquals(UpdateManager.Outcome.Failed("certificado_distinto"), check())

        info = ApkInfo("com.otra", 2, cert)
        store.failures.clear()
        assertEquals(UpdateManager.Outcome.Failed("paquete_distinto"), check())

        info = ApkInfo("com.app", 9, cert)
        store.failures.clear()
        assertEquals(UpdateManager.Outcome.Failed("version_distinta"), check())
        assertTrue(installs.isEmpty())
    }

    @Test
    fun unApkQueNoCoincideNoSeReintenta() {
        documents = listOf(manifest())
        downloadBytes = "otro".toByteArray()
        check()
        assertEquals(UpdateManager.Outcome.Skipped("demasiados_intentos"), check())
        assertEquals(1, downloads)
    }

    @Test
    fun noInstalaConLaAppOcupadaYConRedMedidaOBateriaBaja() {
        documents = listOf(manifest())
        conditions = conditions.copy(busy = true)
        assertEquals(UpdateManager.Outcome.Skipped("app_ocupada"), check(explicit = true))
        conditions = conditions.copy(busy = false, metered = true)
        assertEquals(UpdateManager.Outcome.Skipped("red_medida"), check())
        conditions = conditions.copy(metered = false, batteryPct = 10)
        assertEquals(UpdateManager.Outcome.Skipped("bateria_baja"), check())
        updates = updates.copy(requireCharging = true)
        conditions = conditions.copy(batteryPct = 90)
        assertEquals(UpdateManager.Outcome.Skipped("sin_cargador"), check())
        assertTrue(installs.isEmpty())
    }

    @Test
    fun respetaLaVentanaHorariaSalvoPedidoExplicito() {
        documents = listOf(manifest())
        clock = ZonedDateTime.of(2026, 12, 18, 14, 0, 0, 0, ZoneId.of("America/Bogota")).toInstant().toEpochMilli()
        assertEquals(UpdateManager.Outcome.Skipped("fuera_de_ventana"), check())
        assertEquals(UpdateManager.Outcome.Installed("com.app", 2), check(explicit = true))
    }

    @Test
    fun laVentanaSeMideEnLaZonaDeLaPoliticaNoEnLaDelTelefono() {
        documents = listOf(manifest())
        updates = updates.copy(timezone = "Asia/Tokyo") // 02:00 Bogotá = 16:00 Tokio
        assertEquals(UpdateManager.Outcome.Skipped("fuera_de_ventana"), check())
    }

    @Test
    fun elDespliegueEscalonadoDejaFueraAUnGrupo() {
        documents = listOf(manifest(rollout = 0))
        assertEquals(UpdateManager.Outcome.Skipped("fuera_del_despliegue"), check())
        documents = listOf(manifest(rollout = 100))
        assertEquals(UpdateManager.Outcome.Installed("com.app", 2), check())
    }

    @Test
    fun noInstalaSiElAgenteEsMuyViejo() {
        documents = listOf(manifest(minAgent = 6))
        assertEquals(UpdateManager.Outcome.Skipped("agente_muy_viejo"), check())
    }

    @Test
    fun elInstaladorQueFallaReintentaConEsperaYSeRindeALaTercera() {
        documents = listOf(manifest())
        installProblem = "estado_1"
        assertEquals(UpdateManager.Outcome.Failed("instalador: estado_1"), check())
        assertEquals(UpdateManager.Outcome.Skipped("espera_entre_intentos"), check())
        clock += 10 * 60_000
        check()
        clock += 60 * 60_000
        check()
        assertEquals(UpdateManager.Outcome.Skipped("demasiados_intentos"), check())
        assertEquals(3, installs.size)
    }

    @Test
    fun avisaUnaSolaVezQueHayUnaVersionEsperando() {
        documents = listOf(manifest())
        conditions = conditions.copy(busy = true)
        check()
        check()
        assertEquals(listOf("com.app" to 2L), pending)
        assertTrue(audit.single().startsWith("actualización pendiente com.app 2"))
    }

    @Test
    fun noAvisaDeLoQueNuncaSeInstalaniDeLoQueSeInstala() {
        documents = listOf(manifest(rollout = 0), manifest(pkg = "otra.app"), manifest(code = 1))
        check()
        assertTrue(pending.isEmpty())
        documents = listOf(manifest())
        assertEquals(UpdateManager.Outcome.Installed("com.app", 2), check())
        assertTrue(pending.isEmpty())
    }

    @Test
    fun avisaTambienPorLaVentanaYLaBateria() {
        documents = listOf(manifest())
        clock = ZonedDateTime.of(2026, 12, 18, 14, 0, 0, 0, ZoneId.of("America/Bogota")).toInstant().toEpochMilli()
        check()
        assertEquals(1, pending.size)
    }

    @Test
    fun alReiniciarTrasAutoactualizarseSeConfirmaLoInstalado() {
        store.installing = "co.intact.argos.agent:6"
        installed = installed + ("co.intact.argos.agent" to 6L)
        manager().reconcile()
        assertTrue(audit.single().startsWith("instalado co.intact.argos.agent 6"))
        assertEquals(null, store.installing)
    }
}
