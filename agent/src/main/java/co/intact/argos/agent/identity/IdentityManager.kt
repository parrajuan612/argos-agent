package co.intact.argos.agent.identity

import co.intact.argos.agent.audit.AuditResult
import co.intact.argos.agent.net.AgentApi
import co.intact.argos.agent.net.ApiException
import co.intact.argos.protocol.ChallengeRequest
import co.intact.argos.protocol.Ed25519
import co.intact.argos.protocol.EnrollRequest
import co.intact.argos.protocol.TokenRequest
import co.intact.argos.protocol.authMessage
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.MessageDigest

data class DeviceToken(
    val value: String,
    val expiresAt: Long,
)

class NotEnrolledException : IllegalStateException("El equipo aún no está enrolado")

/**
 * Identidad del dispositivo (§8): enrolamiento, token por reto-respuesta y hora del servidor.
 * Las llamadas de red bloquean: se usan fuera del hilo principal.
 */
class IdentityManager(
    private val store: IdentityStore,
    private val crypto: DeviceCrypto,
    private val api: (apiUrl: String) -> AgentApi,
    private val hardware: () -> Hardware,
    private val audit: (detail: String, result: String) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    private val monotonic: () -> Long,
    private val bootCount: () -> Int,
) {
    data class Hardware(
        val serial: String,
        val model: String,
    )

    private var cached: DeviceToken? = null

    val identity: Identity? get() = store.identity

    val enrolled: Boolean get() = store.identity != null

    /**
     * Hora del servidor según el último contacto, aunque el reloj del equipo esté mal o lo cambien.
     * Tras un reinicio se usa la diferencia que tenía el reloj del equipo en ese contacto.
     */
    fun serverNow(): Long {
        val seen = store.serverTime ?: return clock()
        return if (seen.bootCount == bootCount()) {
            seen.serverMillis + (monotonic() - seen.monotonicMillis)
        } else {
            clock() + seen.wallOffsetMillis
        }
    }

    /** El servidor respondió [serverTime] a una petición enviada en [sentAt] (reloj monotónico). */
    fun noteServerTime(
        serverTime: Long,
        sentAt: Long,
    ) {
        val now = monotonic()
        val elapsedSinceReply = (now - sentAt) / 2
        store.serverTime =
            ServerTime(
                serverMillis = serverTime + elapsedSinceReply,
                monotonicMillis = now,
                bootCount = bootCount(),
                wallOffsetMillis = serverTime + elapsedSinceReply - clock(),
            )
    }

    /** Marca para medir el viaje de una petición. */
    fun requestStarted(): Long = monotonic()

    @Synchronized
    fun enroll(request: PendingEnrollment): Identity {
        check(!enrolled) { "El equipo ya está enrolado" }
        try {
            crypto.ensureKeys(MessageDigest.getInstance("SHA-256").digest(request.token.toByteArray()))
            val device = hardware()
            val sentAt = requestStarted()
            val response =
                api(request.apiUrl).enroll(
                    EnrollRequest(
                        enrollmentToken = request.token,
                        publicKey = crypto.publicKey(),
                        encryptionKey = crypto.encryptionKey(),
                        attestation = crypto.attestation(),
                        serial = device.serial,
                        model = device.model,
                    ),
                )
            if (Ed25519.decodeKey(response.serverKey) == null) throw IOException("Llave del servidor inválida")
            crypto.importUnlockSecret(response.encryptedSecret)
            noteServerTime(response.serverTime, sentAt)
            val identity = Identity(response.deviceId, response.tenantId, response.serverKey, request.apiUrl)
            store.identity = identity
            store.pending = null
            cached = null
            audit("enrolado deviceId=${identity.deviceId} tenant=${identity.tenantId}", AuditResult.OK)
            return identity
        } catch (e: IOException) {
            audit("enrolamiento ${e.message}", AuditResult.FAILED)
            throw e
        } catch (e: GeneralSecurityException) {
            audit("enrolamiento llaves: ${e.javaClass.simpleName}", AuditResult.FAILED)
            throw e
        }
    }

    /** Token vigente; lo renueva si le queda menos de un minuto. */
    @Synchronized
    fun token(): DeviceToken {
        val identity = store.identity ?: throw NotEnrolledException()
        cached?.takeIf { it.expiresAt - serverNow() > RENEW_MARGIN_MILLIS }?.let { return it }
        val client = api(identity.apiUrl)
        val nonce = client.challenge(ChallengeRequest(identity.deviceId)).nonce
        val signature = crypto.sign(authMessage(identity.deviceId, nonce))
        val sentAt = requestStarted()
        val response =
            try {
                client.token(TokenRequest(identity.deviceId, nonce, signature))
            } catch (e: ApiException) {
                audit("autenticacion HTTP ${e.status}", AuditResult.FAILED)
                throw e
            }
        noteServerTime(response.serverTime, sentAt)
        return DeviceToken(response.token, response.expiresAt).also { cached = it }
    }

    /** Cambia un token que el servidor rechazó; si ya hay otro más nuevo en caché, lo entrega sin pedir uno más. */
    @Synchronized
    fun refresh(rejected: String): DeviceToken {
        if (cached?.value == rejected) cached = null
        return token()
    }

    @Synchronized
    fun forgetToken() {
        cached = null
    }

    /** Solo para desarrollo: olvida el enrolamiento (las llaves del equipo se conservan). */
    @Synchronized
    fun reset() {
        store.identity = null
        store.pending = null
        store.serverTime = null
        cached = null
    }

    private companion object {
        const val RENEW_MARGIN_MILLIS = 60_000L
    }
}
