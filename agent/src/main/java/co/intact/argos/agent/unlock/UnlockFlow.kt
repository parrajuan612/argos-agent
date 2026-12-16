package co.intact.argos.agent.unlock

import co.intact.argos.agent.ArgosAgentApp
import co.intact.argos.agent.audit.AuditActor
import co.intact.argos.agent.state.AgentEvent

/** Si el reto se superó, entra a MANTENIMIENTO (la máquina de estados lo rechaza desde BLOQUEADO). */
fun ArgosAgentApp.enterMaintenance(result: UnlockResult): Boolean {
    if (result !is UnlockResult.Accepted) return false
    val until = System.currentTimeMillis() + result.durationMinutes * 60_000L
    return coordinator.dispatch(AgentEvent.StartMaintenance(until, result.via), AuditActor.LOCAL).accepted
}
