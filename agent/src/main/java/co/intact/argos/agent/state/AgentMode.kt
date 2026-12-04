package co.intact.argos.agent.state

import co.intact.argos.agent.api.AgentState

/** Estados del dispositivo (SDD §5). */
enum class AgentMode(
    val apiValue: Int,
) {
    UNMANAGED(AgentState.MODE_UNMANAGED),
    PROVISIONING(AgentState.MODE_PROVISIONING),
    KIOSK(AgentState.MODE_KIOSK),
    MAINTENANCE(AgentState.MODE_MAINTENANCE),
    LOCKED(AgentState.MODE_LOCKED),
}

/** Por qué está BLOQUEADO (se muestra en la pantalla de bloqueo, §5). */
enum class LockReason {
    /** Comando LOCK desde Intact (F4). */
    ADMIN,

    /** Licencia vencida: N días sin contacto con el servidor (§7, F4). */
    LEASE_EXPIRED,
}

/** Cómo se entró a MANTENIMIENTO (§6); queda en la auditoría. */
enum class MaintenanceVia {
    REMOTE_COMMAND,
    SIGNED_QR,
    HMAC_CODE,
}

/**
 * Estado persistido del agente. Tiempos en milisegundos epoch.
 * `maintenanceUntil` solo tiene sentido en MANTENIMIENTO; `lockReason` y `lockMessage` en BLOQUEADO.
 */
data class AgentStatus(
    val mode: AgentMode = AgentMode.UNMANAGED,
    val maintenanceUntil: Long = 0,
    val maintenanceVia: MaintenanceVia? = null,
    val lockReason: LockReason? = null,
    val lockMessage: String = "",
)
