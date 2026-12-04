package co.intact.argos.agent.provisioning

import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import co.intact.argos.agent.adminExtrasKeys
import co.intact.argos.agent.agentApp
import co.intact.argos.agent.audit.AuditActor
import co.intact.argos.agent.audit.AuditResult
import co.intact.argos.agent.audit.AuditType

/**
 * `GET_PROVISIONING_MODE` (obligatorio desde Android 12): el asistente pregunta qué modo queremos.
 * El agente solo funciona como dispositivo totalmente administrado (Device Owner, SDD §1 y §12).
 */
class GetProvisioningModeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val allowed = allowedModes(intent)
        val fullyManagedAllowed = allowed == null || DevicePolicyManager.PROVISIONING_MODE_FULLY_MANAGED_DEVICE in allowed
        agentApp.auditLog.log(
            AuditType.PROVISIONING_MODE_REQUESTED,
            AuditActor.SYSTEM,
            "permitidos=${allowed?.toList()} extras=${adminExtrasKeys(intent)}",
            if (fullyManagedAllowed) AuditResult.OK else AuditResult.REJECTED,
        )
        if (fullyManagedAllowed) {
            setResult(
                RESULT_OK,
                Intent().putExtra(
                    DevicePolicyManager.EXTRA_PROVISIONING_MODE,
                    DevicePolicyManager.PROVISIONING_MODE_FULLY_MANAGED_DEVICE,
                ),
            )
        } else {
            setResult(RESULT_CANCELED)
        }
        finish()
    }

    private fun allowedModes(intent: Intent): IntArray? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            intent.getIntArrayExtra(DevicePolicyManager.EXTRA_PROVISIONING_ALLOWED_PROVISIONING_MODES)
        } else {
            null
        }
}
