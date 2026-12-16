package co.intact.argos.agent.audit

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * Registro de auditoría (SDD §9.6). `log` no bloquea al llamador (receptores, binder);
 * `record` es la versión suspendida para quien necesita esperar la escritura.
 */
class AuditLog(
    private val dao: AuditDao,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val mirrorToLogcat: Boolean = false,
) {
    suspend fun record(
        type: String,
        actor: String,
        detail: String,
        result: String,
    ): AuditEvent {
        val event = AuditEvent(ts = clock(), type = type, actor = actor, detail = detail, result = result)
        val id = dao.insert(event)
        if (mirrorToLogcat) Log.i(TAG, "$type actor=$actor result=$result $detail")
        return event.copy(id = id)
    }

    fun log(
        type: String,
        actor: String,
        detail: String,
        result: String,
    ) {
        scope.launch { record(type, actor, detail, result) }
    }

    /** Borra lo que pase de [RETENTION_DAYS] días. */
    suspend fun prune(): Int = dao.deleteOlderThan(clock() - TimeUnit.DAYS.toMillis(RETENTION_DAYS))

    suspend fun recent(limit: Int): List<AuditEvent> = dao.recent(limit)

    companion object {
        const val TAG = "ArgosAudit"
        const val RETENTION_DAYS = 30L
    }
}
