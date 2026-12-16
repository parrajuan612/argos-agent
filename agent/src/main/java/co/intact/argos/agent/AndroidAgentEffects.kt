package co.intact.argos.agent

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import co.intact.argos.agent.kiosk.KioskHomeActivity
import co.intact.argos.agent.kiosk.LockedActivity
import co.intact.argos.agent.maintenance.MaintenanceBand
import co.intact.argos.agent.state.AgentMode
import co.intact.argos.agent.state.AgentStatus

/** Efectos en Android de un cambio de estado. */
class AndroidAgentEffects(
    private val context: Context,
    private val onStatus: (AgentStatus) -> Unit,
) : AgentEffects {
    override fun sync(status: AgentStatus) {
        if (status.mode == AgentMode.MAINTENANCE) {
            MaintenanceBand.show(context, status.maintenanceUntil)
        } else {
            MaintenanceBand.hide(context)
        }
        // Sin Device Owner el agente no debe ofrecerse como pantalla de inicio.
        if (status.mode == AgentMode.UNMANAGED) {
            context.packageManager.setComponentEnabledSetting(
                ComponentName(context, KioskHomeActivity::class.java),
                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
                PackageManager.DONT_KILL_APP,
            )
        }
        onStatus(status)
    }

    override fun navigate(status: AgentStatus) {
        val screen =
            when (status.mode) {
                AgentMode.KIOSK, AgentMode.MAINTENANCE -> KioskHomeActivity::class.java
                AgentMode.LOCKED -> LockedActivity::class.java
                AgentMode.UNMANAGED, AgentMode.PROVISIONING -> return
            }
        // El Device Owner puede abrir pantallas desde segundo plano.
        context.startActivity(
            Intent(context, screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
    }
}
