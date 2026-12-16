package co.intact.argos.agent.maintenance

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import co.intact.argos.agent.agentApp
import co.intact.argos.agent.state.AgentEvent
import co.intact.argos.agent.state.EndCause

/** Botón "Terminar" de la banda y alarma de vencimiento. */
class MaintenanceReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val cause =
            when (intent.action) {
                ACTION_END -> EndCause.USER
                ACTION_EXPIRED -> EndCause.EXPIRED
                else -> return
            }
        context.agentApp.coordinator.dispatch(AgentEvent.EndMaintenance(cause))
    }

    companion object {
        const val ACTION_END = "co.intact.argos.agent.action.END_MAINTENANCE"
        const val ACTION_EXPIRED = "co.intact.argos.agent.action.MAINTENANCE_EXPIRED"
    }
}
