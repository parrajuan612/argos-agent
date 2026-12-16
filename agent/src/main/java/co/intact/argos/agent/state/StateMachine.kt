package co.intact.argos.agent.state

/** Eventos que mueven la máquina de estados (SDD §5). */
sealed interface AgentEvent {
    /** El agente quedó como Device Owner. */
    data object DeviceOwnerGranted : AgentEvent

    /** Se quitó el Device Owner (solo posible en builds testOnly): se olvida el estado. */
    data object DeviceOwnerRemoved : AgentEvent

    /** Enrolado + política aplicada (en F2: política local de desarrollo). */
    data object ProvisioningCompleted : AgentEvent

    data class StartMaintenance(
        val until: Long,
        val via: MaintenanceVia,
    ) : AgentEvent

    data class EndMaintenance(
        val cause: EndCause,
    ) : AgentEvent

    data class Lock(
        val reason: LockReason,
        val message: String = "",
    ) : AgentEvent

    data object Unlock : AgentEvent

    /** El equipo encendió: MANTENIMIENTO no sobrevive a un reinicio (§5, §6.4). */
    data object Boot : AgentEvent

    /** Paso del tiempo: vence el mantenimiento. */
    data object Tick : AgentEvent
}

enum class EndCause { USER, REMOTE_COMMAND, EXPIRED, REBOOT }

/** Resultado de procesar un evento. Si se rechaza, `next == previous` y `rejection` dice por qué (se audita). */
data class Transition(
    val previous: AgentStatus,
    val next: AgentStatus,
    val event: AgentEvent,
    val rejection: String? = null,
) {
    val accepted: Boolean get() = rejection == null
    val modeChanged: Boolean get() = previous.mode != next.mode
}

/**
 * Máquina de estados pura (sin Android) de SDD §5:
 * - SIN_ADMINISTRAR → APROVISIONANDO → KIOSCO.
 * - KIOSCO ⇄ MANTENIMIENTO (vence solo, por comando, botón o reinicio).
 * - KIOSCO/MANTENIMIENTO → BLOQUEADO (LOCK o licencia vencida); BLOQUEADO → KIOSCO (UNLOCK o licencia renovada).
 * - BLOQUEADO tiene prioridad: no se puede iniciar MANTENIMIENTO desde BLOQUEADO.
 */
class StateMachine(
    private val clock: () -> Long,
    private val maxMaintenanceMinutes: () -> Int,
) {
    fun reduce(
        current: AgentStatus,
        event: AgentEvent,
    ): Transition {
        val now = clock()
        fun to(next: AgentStatus) = Transition(current, next, event)
        fun reject(why: String) = Transition(current, current, event, why)
        val mode = current.mode

        return when (event) {
            AgentEvent.DeviceOwnerGranted ->
                if (mode == AgentMode.UNMANAGED) to(AgentStatus(AgentMode.PROVISIONING)) else reject("ya administrado ($mode)")

            AgentEvent.DeviceOwnerRemoved -> to(AgentStatus(AgentMode.UNMANAGED))

            AgentEvent.ProvisioningCompleted ->
                if (mode == AgentMode.PROVISIONING) to(AgentStatus(AgentMode.KIOSK)) else reject("no está aprovisionando ($mode)")

            is AgentEvent.StartMaintenance -> {
                val maxMillis = maxMaintenanceMinutes() * 60_000L
                when {
                    mode == AgentMode.LOCKED -> reject("BLOQUEADO tiene prioridad sobre MANTENIMIENTO")
                    mode != AgentMode.KIOSK && mode != AgentMode.MAINTENANCE -> reject("solo desde KIOSCO ($mode)")
                    event.until <= now -> reject("el mantenimiento ya venció")
                    event.until - now > maxMillis -> reject("excede ${maxMaintenanceMinutes()} min (maintenance.maxMinutes)")
                    else -> to(AgentStatus(AgentMode.MAINTENANCE, maintenanceUntil = event.until, maintenanceVia = event.via))
                }
            }

            is AgentEvent.EndMaintenance ->
                if (mode == AgentMode.MAINTENANCE) to(AgentStatus(AgentMode.KIOSK)) else reject("no está en MANTENIMIENTO ($mode)")

            is AgentEvent.Lock ->
                if (mode == AgentMode.KIOSK || mode == AgentMode.MAINTENANCE || mode == AgentMode.LOCKED) {
                    to(AgentStatus(AgentMode.LOCKED, lockReason = event.reason, lockMessage = event.message))
                } else {
                    reject("no se bloquea un equipo sin aprovisionar ($mode)")
                }

            AgentEvent.Unlock ->
                if (mode == AgentMode.LOCKED) to(AgentStatus(AgentMode.KIOSK)) else reject("no está BLOQUEADO ($mode)")

            AgentEvent.Boot ->
                if (mode == AgentMode.MAINTENANCE) to(AgentStatus(AgentMode.KIOSK)) else to(current)

            AgentEvent.Tick ->
                if (mode == AgentMode.MAINTENANCE && now >= current.maintenanceUntil) to(AgentStatus(AgentMode.KIOSK)) else to(current)
        }
    }
}
