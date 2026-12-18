package co.intact.argos.agent.license

import android.content.Context
import androidx.core.content.edit
import co.intact.argos.protocol.License
import co.intact.argos.protocol.SignedDocument

/** Última licencia buena (tal como la firmó el servidor) y el instante más tardío que el equipo ha visto. */
interface LicenseStore {
    var signed: String?
    var highWater: Long
}

class PrefsLicenseStore(
    context: Context,
) : LicenseStore {
    private val prefs =
        context.createDeviceProtectedStorageContext().getSharedPreferences("agent_license", Context.MODE_PRIVATE)

    override var signed: String?
        get() = prefs.getString(SIGNED, null)
        set(value) = prefs.edit(commit = true) { putString(SIGNED, value) }

    override var highWater: Long
        get() = prefs.getLong(HIGH_WATER, 0)
        set(value) = prefs.edit(commit = true) { putLong(HIGH_WATER, value) }

    private companion object {
        const val SIGNED = "signed"
        const val HIGH_WATER = "high_water"
    }
}

/** Cómo está la licencia frente a la hora (§7). */
sealed interface LeaseVerdict {
    /** Todavía no hay licencia: no se bloquea a un equipo que no ha recibido ninguna. */
    data object None : LeaseVerdict

    data class Valid(
        val expiresAt: Long,
    ) : LeaseVerdict

    /** Vence dentro de la ventana de aviso. */
    data class Warning(
        val expiresAt: Long,
    ) : LeaseVerdict

    data class Expired(
        val expiresAt: Long,
    ) : LeaseVerdict
}

/**
 * Licencia vigente (§7). Solo se acepta una firmada por el servidor, de este equipo y cliente, todavía vigente y
 * que venza después de la que ya se tiene. La hora es la del servidor y nunca retrocede: se recuerda la mayor
 * que se haya visto, así atrasar el reloj no alarga la licencia.
 */
class LicenseManager(
    private val store: LicenseStore,
    private val serverKeys: () -> List<ByteArray>,
    private val deviceId: () -> String?,
    private val tenantId: () -> String?,
    private val clock: () -> Long,
    private val warningMillis: Long = WARNING_MILLIS,
) {
    sealed interface Outcome {
        data class Accepted(
            val expiresAt: Long,
        ) : Outcome

        data class Rejected(
            val reason: String,
        ) : Outcome
    }

    @Synchronized
    fun accept(signed: String): Outcome {
        val license = parse(signed) ?: return Outcome.Rejected("firma_invalida")
        if (license.deviceId != deviceId()) return Outcome.Rejected("otro_equipo")
        if (license.tenantId != tenantId()) return Outcome.Rejected("otro_cliente")
        val now = now()
        if (license.expiresAt <= now) return Outcome.Rejected("vencida")
        val current = current()
        if (current != null && license.expiresAt <= current.expiresAt) return Outcome.Rejected("no_renueva")
        store.signed = signed
        // La emisión también es un instante que el servidor ya vivió.
        if (license.issuedAt > store.highWater) store.highWater = license.issuedAt
        return Outcome.Accepted(license.expiresAt)
    }

    /** La licencia guardada, verificada de nuevo: lo guardado en disco no se da por bueno. */
    fun current(): License? = store.signed?.let(::parse)?.takeIf { it.deviceId == deviceId() && it.tenantId == tenantId() }

    val expiresAt: Long get() = current()?.expiresAt ?: 0

    /** Hora vigente para la licencia: la del servidor, sin retroceder. */
    @Synchronized
    fun now(): Long {
        val seen = maxOf(clock(), store.highWater)
        if (seen > store.highWater) store.highWater = seen
        return seen
    }

    fun verdict(): LeaseVerdict {
        val expires = current()?.expiresAt ?: return LeaseVerdict.None
        val now = now()
        return when {
            now >= expires -> LeaseVerdict.Expired(expires)
            expires - now <= warningMillis -> LeaseVerdict.Warning(expires)
            else -> LeaseVerdict.Valid(expires)
        }
    }

    /** Cuánto falta para que el veredicto cambie (entrar a la ventana de aviso o vencer); null si no hay licencia. */
    fun millisToNextChange(): Long? {
        val expires = current()?.expiresAt ?: return null
        val now = now()
        val untilWarning = expires - warningMillis - now
        return if (untilWarning > 0) untilWarning else (expires - now).coerceAtLeast(0)
    }

    private fun parse(signed: String) = SignedDocument.verify(serverKeys(), SignedDocument.LICENSE, License.serializer(), signed)

    companion object {
        const val WARNING_MILLIS = 48 * 60 * 60 * 1000L
    }
}
