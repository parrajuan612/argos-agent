package co.intact.argos.agent.provisioning

import android.app.Activity
import android.os.Bundle
import co.intact.argos.agent.adminExtrasKeys
import co.intact.argos.agent.agentApp
import co.intact.argos.agent.audit.AuditActor
import co.intact.argos.agent.audit.AuditResult
import co.intact.argos.agent.audit.AuditType
import co.intact.argos.agent.enrollmentFromExtras

/**
 * `ADMIN_POLICY_COMPLIANCE` (obligatorio desde Android 12): el asistente pide aplicar la política
 * antes de terminar. Pide el enrolamiento (se completa en segundo plano); la política firmada llega en F4.
 */
class PolicyComplianceActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        agentApp.auditLog.log(
            AuditType.ADMIN_POLICY_COMPLIANCE,
            AuditActor.SYSTEM,
            "extras=${adminExtrasKeys(intent)}",
            AuditResult.OK,
        )
        enrollmentFromExtras(intent)?.let(agentApp::requestEnrollment)
        setResult(RESULT_OK)
        finish()
    }
}
