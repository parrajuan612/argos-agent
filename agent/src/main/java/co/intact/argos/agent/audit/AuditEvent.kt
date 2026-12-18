package co.intact.argos.agent.audit

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Evento de auditoría local (SDD §9.6): `{ts, tipo, actor, detalle, resultado}`.
 * `uploaded` marca lo que ya subió en un latido (F3); se conserva 30 días.
 */
@Entity(tableName = "audit_events", indices = [Index("ts"), Index("uploaded")])
data class AuditEvent(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ts: Long,
    val type: String,
    val actor: String,
    val detail: String,
    val result: String,
    val uploaded: Boolean = false,
)

/** Tipos de evento. Los de §9.6 más los de aprovisionamiento de F1. */
object AuditType {
    const val STATE_CHANGED = "STATE_CHANGED"
    const val UNLOCK_ATTEMPT = "UNLOCK_ATTEMPT"
    const val COMMAND_RECEIVED = "COMMAND_RECEIVED"
    const val COMMAND_EXECUTED = "COMMAND_EXECUTED"
    const val POLICY_APPLIED = "POLICY_APPLIED"
    const val POLICY_REJECTED = "POLICY_REJECTED"
    const val LEASE = "LEASE"
    const val INSTALL = "INSTALL"
    const val AIDL_CALLER_REJECTED = "AIDL_CALLER_REJECTED"
    const val ADMIN_ENABLED = "ADMIN_ENABLED"
    const val ADMIN_DISABLED = "ADMIN_DISABLED"
    const val PROVISIONING_MODE_REQUESTED = "PROVISIONING_MODE_REQUESTED"
    const val ADMIN_POLICY_COMPLIANCE = "ADMIN_POLICY_COMPLIANCE"
    const val PROVISIONING_COMPLETE = "PROVISIONING_COMPLETE"
    const val MAINTENANCE_REQUESTED = "MAINTENANCE_REQUESTED"
    const val ENROLLMENT = "ENROLLMENT"
}

/** Quién originó la acción (SDD §9.6). */
object AuditActor {
    const val LOCAL = "local"
    const val REMOTE = "remoto"
    const val SYSTEM = "sistema"
}

object AuditResult {
    const val OK = "ok"
    const val REJECTED = "rechazado"
    const val FAILED = "fallido"
    const val NOT_IMPLEMENTED = "no_implementado"
}
