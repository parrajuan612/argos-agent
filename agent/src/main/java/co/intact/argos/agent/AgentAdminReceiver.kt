package co.intact.argos.agent

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import co.intact.argos.agent.audit.AuditActor
import co.intact.argos.agent.audit.AuditResult
import co.intact.argos.agent.audit.AuditType
import co.intact.argos.agent.state.AgentEvent

/**
 * Receptor de administración del dispositivo. El componente `co.intact.argos.agent/.AgentAdminReceiver`
 * es el que se registra como Device Owner (SDD §12); no se renombra ni se mueve de paquete.
 */
class AgentAdminReceiver : DeviceAdminReceiver() {
    override fun onEnabled(
        context: Context,
        intent: Intent,
    ) {
        val dpm = context.getSystemService(DevicePolicyManager::class.java)
        val owner = dpm.isDeviceOwnerApp(context.packageName)
        context.agentApp.auditLog.log(
            AuditType.ADMIN_ENABLED,
            AuditActor.SYSTEM,
            "deviceOwner=$owner",
            AuditResult.OK,
        )
    }

    /** Con `adb shell dpm set-device-owner` el aviso de propietario llega aparte de onEnabled. */
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        super.onReceive(context, intent)
        if (intent.action == DevicePolicyManager.ACTION_DEVICE_OWNER_CHANGED) context.agentApp.coordinator.start()
    }

    override fun onDisabled(
        context: Context,
        intent: Intent,
    ) {
        context.agentApp.auditLog.log(AuditType.ADMIN_DISABLED, AuditActor.SYSTEM, "", AuditResult.OK)
        context.agentApp.coordinator.dispatch(AgentEvent.DeviceOwnerRemoved)
    }

    override fun onProfileProvisioningComplete(
        context: Context,
        intent: Intent,
    ) {
        // F3: aquí arranca el enrolamiento con los extras del QR (enrollmentToken, tenantId, apiUrl).
        context.agentApp.auditLog.log(
            AuditType.PROVISIONING_COMPLETE,
            AuditActor.SYSTEM,
            "extras=${adminExtrasKeys(intent)}",
            AuditResult.OK,
        )
    }

    companion object {
        fun component(context: Context) = ComponentName(context, AgentAdminReceiver::class.java)
    }
}
