package co.intact.argos.agent.policy

import co.intact.argos.agent.audit.AuditResult
import co.intact.argos.agent.identity.IdentityManager
import co.intact.argos.agent.net.AgentApi

/** Baja la política cuando el latido avisa que el servidor tiene una versión mayor. Bloquea: fuera del hilo principal. */
class PolicySync(
    private val identity: IdentityManager,
    private val api: (apiUrl: String) -> AgentApi,
    private val policies: PolicyManager,
    private val onAccepted: () -> Unit,
    private val audit: (detail: String, result: String) -> Unit,
) {
    fun sync(serverVersion: Long) {
        if (serverVersion <= policies.version) return
        val apiUrl = identity.identity?.apiUrl ?: return
        val signed = api(apiUrl).policy(identity.token().value).policy
        when (val outcome = policies.accept(signed)) {
            is PolicyManager.Outcome.Accepted -> onAccepted()
            // Una política que no pasa las verificaciones se descarta y queda la anterior (§9.1).
            is PolicyManager.Outcome.Rejected ->
                audit("política v$serverVersion descartada: ${outcome.reason}", AuditResult.REJECTED)
        }
    }
}
