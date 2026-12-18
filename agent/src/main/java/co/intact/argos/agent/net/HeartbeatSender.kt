package co.intact.argos.agent.net

import co.intact.argos.agent.audit.AuditDao
import co.intact.argos.agent.identity.IdentityManager
import co.intact.argos.agent.identity.NotEnrolledException
import co.intact.argos.protocol.AuditRecord
import co.intact.argos.protocol.HeartbeatRequest
import co.intact.argos.protocol.HeartbeatResponse
import java.io.IOException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Latido (§9.4): telemetría y auditoría pendiente. Lo que no se pueda enviar queda para el siguiente. */
class HeartbeatSender(
    private val identity: IdentityManager,
    private val audit: AuditDao,
    private val api: (apiUrl: String) -> AgentApi,
    private val telemetry: () -> HeartbeatRequest,
    /** Qué hacer con la versión de política que informa el servidor. */
    private val onPolicyVersion: (Long) -> Unit = {},
    /** Comandos firmados del latido; se ejecutan y se confirman aparte. */
    private val onCommands: (List<String>) -> Unit = {},
    /** Licencia firmada que renueva el latido (§7). */
    private val onLicense: (String) -> Unit = {},
) {
    /** El periódico y el inmediato pueden coincidir: en serie, para no subir dos veces los mismos eventos. */
    private val sending = Mutex()

    suspend fun send(): HeartbeatResponse = sending.withLock { sendPending() }

    private suspend fun sendPending(): HeartbeatResponse {
        val apiUrl = identity.identity?.apiUrl ?: throw NotEnrolledException()
        val pending = audit.pendingUpload(MAX_EVENTS)
        val request =
            telemetry().copy(events = pending.map { AuditRecord(it.ts, it.type, it.actor, it.detail, it.result) })
        val sentAt = identity.requestStarted()
        val response =
            try {
                api(apiUrl).heartbeat(identity.token().value, request)
            } catch (e: ApiException) {
                if (e.status != UNAUTHORIZED) throw e
                // El token guardado dejó de servir: se pide otro y se intenta una vez más.
                identity.forgetToken()
                api(apiUrl).heartbeat(identity.token().value, request)
            }
        identity.noteServerTime(response.serverTime, sentAt)
        if (pending.isNotEmpty()) audit.markUploaded(pending.map { it.id })
        try {
            onPolicyVersion(response.policyVersion)
        } catch (_: IOException) {
            // El latido ya salió bien; la política se vuelve a pedir en el siguiente.
        }
        response.license?.let(onLicense)
        if (response.commands.isNotEmpty()) onCommands(response.commands)
        return response
    }

    private companion object {
        const val MAX_EVENTS = 200
        const val UNAUTHORIZED = 401
    }
}
