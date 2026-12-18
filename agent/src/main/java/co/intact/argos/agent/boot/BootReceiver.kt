package co.intact.argos.agent.boot

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import co.intact.argos.agent.agentApp
import co.intact.argos.agent.state.AgentEvent

/** Al encender, restaura el estado (§5); MANTENIMIENTO no sobrevive a un reinicio. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val coordinator = context.agentApp.coordinator
        when (intent.action) {
            Intent.ACTION_LOCKED_BOOT_COMPLETED, Intent.ACTION_BOOT_COMPLETED -> {
                coordinator.dispatch(AgentEvent.Boot)
                coordinator.start()
                context.agentApp.resumeNetworkWork()
            }
            Intent.ACTION_MY_PACKAGE_REPLACED -> coordinator.start()
        }
    }
}
