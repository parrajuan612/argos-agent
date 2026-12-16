package co.intact.argos.agent.provisioning

import android.app.Activity
import android.os.Bundle
import co.intact.argos.agent.adminExtrasKeys
import co.intact.argos.agent.agentApp
import co.intact.argos.agent.audit.AuditActor
import co.intact.argos.agent.audit.AuditResult
import co.intact.argos.agent.audit.AuditType

/**
 * `ADMIN_POLICY_COMPLIANCE` (obligatorio desde Android 12): el asistente pide aplicar la política
 * antes de terminar. En F1 solo se audita y se acepta; F3/F4 enrolan y aplican la política aquí.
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
        setResult(RESULT_OK)
        finish()
    }
}
