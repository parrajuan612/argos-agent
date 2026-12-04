package co.intact.argos.agent.state

import co.intact.argos.agent.audit.AuditActor
import co.intact.argos.agent.audit.AuditLog
import co.intact.argos.agent.audit.AuditResult
import co.intact.argos.agent.audit.AuditType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Única puerta para cambiar el estado: reduce el evento, persiste, audita (§0.6) y publica.
 * Los efectos (aplicar política, abrir pantallas, avisar a la app Argos) se suscriben a [status].
 * Sincronizado: los eventos llegan del binder, receptores, alarmas y la UI.
 */
class AgentStateController(
    private val machine: StateMachine,
    private val store: StateStore,
    private val audit: AuditLog,
) {
    private val state = MutableStateFlow(store.load())
    val status: StateFlow<AgentStatus> = state.asStateFlow()

    @Synchronized
    fun dispatch(
        event: AgentEvent,
        actor: String,
    ): Transition {
        val transition = machine.reduce(state.value, event)
        if (transition.next != transition.previous) {
            store.save(transition.next)
            state.value = transition.next
        }
        if (transition.modeChanged || !transition.accepted) {
            audit.log(
                AuditType.STATE_CHANGED,
                actor,
                "${transition.previous.mode} → ${transition.next.mode} por ${describe(event)}" +
                    (transition.rejection?.let { " · $it" } ?: ""),
                if (transition.accepted) AuditResult.OK else AuditResult.REJECTED,
            )
        }
        return transition
    }

    private fun describe(event: AgentEvent): String =
        when (event) {
            is AgentEvent.StartMaintenance -> "START_MAINTENANCE via=${event.via}"
            is AgentEvent.EndMaintenance -> "END_MAINTENANCE causa=${event.cause}"
            is AgentEvent.Lock -> "LOCK motivo=${event.reason}"
            else -> event::class.simpleName.orEmpty()
        }

    companion object {
        /** Actor del evento según su origen (§9.6). */
        fun actorFor(event: AgentEvent): String =
            when (event) {
                is AgentEvent.StartMaintenance ->
                    if (event.via == MaintenanceVia.REMOTE_COMMAND) AuditActor.REMOTE else AuditActor.LOCAL
                is AgentEvent.EndMaintenance ->
                    when (event.cause) {
                        EndCause.USER -> AuditActor.LOCAL
                        EndCause.REMOTE_COMMAND -> AuditActor.REMOTE
                        else -> AuditActor.SYSTEM
                    }
                is AgentEvent.Lock, AgentEvent.Unlock -> AuditActor.REMOTE
                else -> AuditActor.SYSTEM
            }
    }
}
