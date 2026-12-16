package co.intact.argos.agent.state

import android.content.Context
import android.content.SharedPreferences

/** Persistencia del estado (§5: "el estado se persiste"). */
interface StateStore {
    fun load(): AgentStatus

    fun save(status: AgentStatus)
}

/**
 * En almacenamiento protegido del dispositivo: se puede leer en LOCKED_BOOT_COMPLETED, antes de que el
 * usuario desbloquee, para que el agente restaure el estado primero (§5). `commit()` síncrono: un corte
 * de energía justo después de bloquear no debe dejar el equipo desbloqueado.
 */
class PrefsStateStore(
    context: Context,
) : StateStore {
    private val prefs: SharedPreferences =
        context.createDeviceProtectedStorageContext().getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun load(): AgentStatus =
        AgentStatus(
            mode = enumOrNull<AgentMode>(prefs.getString(KEY_MODE, null)) ?: AgentMode.UNMANAGED,
            maintenanceUntil = prefs.getLong(KEY_MAINT_UNTIL, 0),
            maintenanceVia = enumOrNull<MaintenanceVia>(prefs.getString(KEY_MAINT_VIA, null)),
            lockReason = enumOrNull<LockReason>(prefs.getString(KEY_LOCK_REASON, null)),
            lockMessage = prefs.getString(KEY_LOCK_MESSAGE, "").orEmpty(),
        )

    override fun save(status: AgentStatus) {
        val ok =
            prefs
                .edit()
                .putString(KEY_MODE, status.mode.name)
                .putLong(KEY_MAINT_UNTIL, status.maintenanceUntil)
                .putString(KEY_MAINT_VIA, status.maintenanceVia?.name)
                .putString(KEY_LOCK_REASON, status.lockReason?.name)
                .putString(KEY_LOCK_MESSAGE, status.lockMessage)
                .commit()
        check(ok) { "No se pudo persistir el estado del agente" }
    }

    private inline fun <reified E : Enum<E>> enumOrNull(name: String?): E? = enumValues<E>().firstOrNull { it.name == name }

    private companion object {
        const val FILE = "agent_state"
        const val KEY_MODE = "mode"
        const val KEY_MAINT_UNTIL = "maintenance_until"
        const val KEY_MAINT_VIA = "maintenance_via"
        const val KEY_LOCK_REASON = "lock_reason"
        const val KEY_LOCK_MESSAGE = "lock_message"
    }
}
