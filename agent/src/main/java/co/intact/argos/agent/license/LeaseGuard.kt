package co.intact.argos.agent.license

import co.intact.argos.agent.audit.AuditResult
import co.intact.argos.agent.audit.AuditType
import co.intact.argos.agent.state.AgentEvent
import co.intact.argos.agent.state.AgentMode
import co.intact.argos.agent.state.AgentStatus
import co.intact.argos.agent.state.LockReason
import co.intact.argos.agent.state.Transition

/**
 * Aplica la licencia al estado del equipo (§7): vencida → BLOQUEADO; renovada → de vuelta al kiosco; y avisa
 * 48 h antes. Solo bloquea si el cliente tiene la cláusula (`lease.enforced`); sin ella la licencia solo informa.
 */
class LeaseGuard(
    private val licenses: LicenseManager,
    private val enforced: () -> Boolean,
    private val status: () -> AgentStatus,
    private val dispatch: (AgentEvent) -> Transition,
    private val onWarning: (expiresAt: Long) -> Unit,
    /** Vuelve a mirar dentro de tanto tiempo (alarma). */
    private val scheduleCheck: (delayMillis: Long) -> Unit,
    private val audit: (type: String, detail: String, result: String) -> Unit,
) {
    private var warnedFor = 0L

    @Synchronized
    fun check() {
        val verdict = licenses.verdict()
        val current = status()
        val lockedByLease = current.mode == AgentMode.LOCKED && current.lockReason == LockReason.LEASE_EXPIRED
        when {
            verdict is LeaseVerdict.Expired && enforced() -> {
                if (current.mode == AgentMode.KIOSK || current.mode == AgentMode.MAINTENANCE) {
                    audit(AuditType.LEASE, "licencia vencida", AuditResult.OK)
                    dispatch(AgentEvent.Lock(LockReason.LEASE_EXPIRED))
                }
            }

            lockedByLease -> {
                // Renovada, o el cliente ya no exige la licencia.
                audit(AuditType.LEASE, "licencia renovada", AuditResult.OK)
                dispatch(AgentEvent.Unlock)
            }

            verdict is LeaseVerdict.Warning && verdict.expiresAt != warnedFor -> {
                warnedFor = verdict.expiresAt
                audit(AuditType.LEASE, "aviso: la licencia vence en menos de 48 h", AuditResult.OK)
                onWarning(verdict.expiresAt)
            }
        }
        licenses.millisToNextChange()?.takeIf { verdict !is LeaseVerdict.Expired }?.let(scheduleCheck)
    }
}
