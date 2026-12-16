package co.intact.argos.agent.identity

import android.content.Context
import android.content.SharedPreferences

/** Lo que queda del enrolamiento (§8.3). La llave del servidor queda fijada. */
data class Identity(
    val deviceId: String,
    val tenantId: String,
    val serverKey: String,
    val apiUrl: String,
)

/** Enrolamiento pedido (QR o adb) y todavía sin completar. */
data class PendingEnrollment(
    val token: String,
    val apiUrl: String,
)

/** Hora del servidor vista en el último contacto. */
data class ServerTime(
    val serverMillis: Long,
    /** Reloj monotónico y arranque en que se vio: mientras no se reinicie, da la hora exacta. */
    val monotonicMillis: Long,
    val bootCount: Int,
    /** Hora del servidor menos hora del equipo: respaldo tras un reinicio. */
    val wallOffsetMillis: Long,
)

interface IdentityStore {
    var identity: Identity?
    var pending: PendingEnrollment?
    var serverTime: ServerTime?
}

class PrefsIdentityStore(
    context: Context,
) : IdentityStore {
    private val prefs: SharedPreferences =
        context.createDeviceProtectedStorageContext().getSharedPreferences("agent_identity", Context.MODE_PRIVATE)

    override var identity: Identity?
        get() {
            val id = prefs.getString("device_id", null) ?: return null
            return Identity(id, text("tenant_id"), text("server_key"), text("api_url"))
        }
        set(value) =
            write {
                putString("device_id", value?.deviceId)
                putString("tenant_id", value?.tenantId)
                putString("server_key", value?.serverKey)
                putString("api_url", value?.apiUrl)
            }

    override var pending: PendingEnrollment?
        get() {
            val token = prefs.getString("pending_token", null) ?: return null
            return PendingEnrollment(token, text("pending_url"))
        }
        set(value) =
            write {
                putString("pending_token", value?.token)
                putString("pending_url", value?.apiUrl)
            }

    override var serverTime: ServerTime?
        get() {
            val server = prefs.getLong("server_millis", 0).takeIf { it != 0L } ?: return null
            return ServerTime(
                server,
                prefs.getLong("server_monotonic", 0),
                prefs.getInt("server_boot", -1),
                prefs.getLong("server_offset", 0),
            )
        }
        set(value) =
            write {
                putLong("server_millis", value?.serverMillis ?: 0)
                putLong("server_monotonic", value?.monotonicMillis ?: 0)
                putInt("server_boot", value?.bootCount ?: -1)
                putLong("server_offset", value?.wallOffsetMillis ?: 0)
            }

    private fun text(key: String) = prefs.getString(key, "").orEmpty()

    private fun write(block: SharedPreferences.Editor.() -> Unit) {
        check(prefs.edit().apply(block).commit()) { "No se pudo persistir la identidad" }
    }
}
