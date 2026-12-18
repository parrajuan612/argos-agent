package co.intact.argos.mock

import co.intact.argos.protocol.ApiJson
import co.intact.argos.protocol.Challenge
import co.intact.argos.protocol.ChallengeRequest
import co.intact.argos.protocol.ChallengeResponse
import co.intact.argos.protocol.DevKeys
import co.intact.argos.protocol.DeviceJwt
import co.intact.argos.protocol.EnrollRequest
import co.intact.argos.protocol.EnrollResponse
import co.intact.argos.protocol.EnrollmentTokenRequest
import co.intact.argos.protocol.EnrollmentTokenResponse
import co.intact.argos.protocol.HeartbeatRequest
import co.intact.argos.protocol.HeartbeatResponse
import co.intact.argos.protocol.HmacCode
import co.intact.argos.protocol.SecretEnvelope
import co.intact.argos.protocol.TokenRequest
import co.intact.argos.protocol.TokenResponse
import co.intact.argos.protocol.UnlockToken
import co.intact.argos.protocol.UnlockTokenRequest
import co.intact.argos.protocol.UnlockTokenResponse
import co.intact.argos.protocol.authMessage
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.request.header
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.routing.RoutingContext
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.routing
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import java.io.File
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

private const val TICKET_MILLIS = 24 * 60 * 60 * 1000L
private const val NONCE_MILLIS = 2 * 60 * 1000L
private const val SECRET_BYTES = 32
internal const val MAX_STORED_EVENTS = 500

fun main() {
    val port = System.getenv("PORT")?.toIntOrNull() ?: 8080
    val keys = DevKeys.load() ?: error("Faltan las llaves: corre `argos-cli dev init`.")
    val store = MockStore(File(DevKeys.defaultDir(), "mock-store.json"))
    // Para probar el bloqueo por licencia sin esperar días.
    val leaseMillis = System.getenv("LEASE_SECONDS")?.toLongOrNull()?.times(1000)
    // Solo en la máquina local: las rutas de administración no piden autenticación.
    embeddedServer(Netty, port = port, host = "127.0.0.1") { module(keys, store, leaseMillis = leaseMillis) }
        .start(wait = true)
}

/** Rutas del contrato §10; las que faltan dicen en qué fase llegan. */
fun Application.module(
    keys: DevKeys,
    store: MockStore = MockStore(),
    clock: () -> Long = System::currentTimeMillis,
    leaseMillis: Long? = null,
) {
    val management = Management(keys, store, clock, leaseMillis)
    val server = MockServer(keys, store, clock, management)
    routing {
        get("/health") { call.respondText("""{"status":"ok"}""", ContentType.Application.Json) }

        post("/agent/v1/enroll") { server.enroll(this) }
        post("/agent/v1/auth/challenge") { server.challenge(this) }
        post("/agent/v1/auth/token") { server.token(this) }
        post("/agent/v1/heartbeat") { server.heartbeat(this) }
        get("/agent/v1/wifi-secrets") { server.authenticated(this) { management.wifiSecrets(this, it) } }
        get("/agent/v1/policy") { server.authenticated(this) { management.policy(this, it) } }
        post("/agent/v1/commands/{id}/ack") { server.authenticated(this) { management.ack(this, it) } }
        get("/agent/v1/releases") { notImplemented("F5") }
        post("/agent/v1/events") { server.authenticated(this) { management.events(this, it) } }

        post("/admin/v1/enrollment-tokens") { server.enrollmentToken(this) }
        post("/admin/v1/devices/{id}/commands") { management.enqueue(this) }
        post("/admin/v1/devices/{id}/unlock-token") { server.unlockToken(this) }
        put("/admin/v1/tenants/{id}/policy") { management.publish(this) }
        put("/admin/v1/tenants/{id}/wifi-secrets/{ref}") { management.putWifiSecret(this) }
    }
}

private class MockServer(
    private val keys: DevKeys,
    private val store: MockStore,
    private val clock: () -> Long,
    private val management: Management,
) {
    /** Ejecuta [handle] solo con un token de dispositivo válido. */
    suspend fun authenticated(
        context: RoutingContext,
        handle: suspend (Device) -> Unit,
    ) = with(context) {
        val bearer =
            call.request
                .header(HttpHeaders.Authorization)
                .orEmpty()
                .removePrefix("Bearer ")
        val device =
            DeviceJwt.verify(keys.publicKey, bearer, clock() / 1000)?.let { store.device(it.sub) }
                ?: return fail(HttpStatusCode.Unauthorized, "token_invalido")
        handle(device)
    }

    suspend fun enrollmentToken(context: RoutingContext) =
        with(context) {
            val request = body(EnrollmentTokenRequest.serializer()) ?: return
            val token = store.randomText()
            val expiresAt = clock() + TICKET_MILLIS
            store.putTicket(token, EnrollmentTicket(request.tenantId, expiresAt))
            reply(EnrollmentTokenResponse.serializer(), EnrollmentTokenResponse(token, expiresAt))
        }

    suspend fun enroll(context: RoutingContext) =
        with(context) {
            val request = body(EnrollRequest.serializer()) ?: return
            val ticket = store.ticket(request.enrollmentToken)
            if (ticket == null || clock() > ticket.expiresAt) return fail(HttpStatusCode.Forbidden, "token_invalido")
            val previous = ticket.deviceId?.let(store::device)
            if (previous != null && previous.publicKey != request.publicKey) {
                return fail(HttpStatusCode.Forbidden, "token_usado")
            }
            val device =
                previous ?: Device(
                    deviceId = "dev-" + store.randomHex(4),
                    tenantId = ticket.tenantId,
                    publicKey = request.publicKey,
                    encryptionKey = request.encryptionKey,
                    secret = store.randomText(SECRET_BYTES),
                    serial = request.serial,
                    model = request.model,
                )
            val sealed =
                try {
                    SecretEnvelope.seal(device.encryptionKey, Base64.getUrlDecoder().decode(device.secret))
                } catch (_: GeneralSecurityException) {
                    return fail(HttpStatusCode.BadRequest, "llave_de_cifrado_invalida")
                } catch (_: IllegalArgumentException) {
                    return fail(HttpStatusCode.BadRequest, "llave_de_cifrado_invalida")
                }
            store.putDevice(device)
            store.putTicket(request.enrollmentToken, ticket.copy(deviceId = device.deviceId))
            reply(
                EnrollResponse.serializer(),
                EnrollResponse(
                    deviceId = device.deviceId,
                    tenantId = device.tenantId,
                    serverKey = Base64.getUrlEncoder().withoutPadding().encodeToString(keys.publicKey),
                    encryptedSecret = sealed,
                    serverTime = clock(),
                ),
            )
        }

    suspend fun challenge(context: RoutingContext) =
        with(context) {
            val request = body(ChallengeRequest.serializer()) ?: return
            if (store.device(request.deviceId) == null) return fail(HttpStatusCode.NotFound, "equipo_desconocido")
            val nonce = store.randomText()
            store.putNonce(request.deviceId, nonce, clock() + NONCE_MILLIS)
            reply(ChallengeResponse.serializer(), ChallengeResponse(nonce))
        }

    suspend fun token(context: RoutingContext) =
        with(context) {
            val request = body(TokenRequest.serializer()) ?: return
            val device = store.device(request.deviceId)
            if (device == null ||
                !store.consumeNonce(request.deviceId, request.nonce, clock()) ||
                !signedBy(device, request)
            ) {
                return fail(HttpStatusCode.Unauthorized, "autenticacion_fallida")
            }
            val now = clock() / 1000
            val claims = DeviceJwt.Claims(device.deviceId, device.tenantId, now, now + DeviceJwt.LIFETIME_SECONDS)
            reply(
                TokenResponse.serializer(),
                TokenResponse(DeviceJwt.issue(keys.privateKey, claims), claims.exp * 1000, clock()),
            )
        }

    suspend fun heartbeat(context: RoutingContext) =
        authenticated(context) { device ->
            with(context) {
                val request = body(HeartbeatRequest.serializer()) ?: return@authenticated
                store.putDevice(
                    device.copy(
                        lastHeartbeat = clock(),
                        lastState = request.state,
                        events = (device.events + request.events).takeLast(MAX_STORED_EVENTS),
                    ),
                )
                reply(HeartbeatResponse.serializer(), management.heartbeatResponse(device))
            }
        }

    suspend fun unlockToken(context: RoutingContext) =
        with(context) {
            val request = body(UnlockTokenRequest.serializer()) ?: return
            val device =
                store.device(call.parameters["id"].orEmpty())
                    ?: return fail(HttpStatusCode.NotFound, "equipo_desconocido")
            val challenge = request.challenge.trim().uppercase()
            val nonce = challenge.substringAfter('-', "")
            if (challenge.substringBefore('-') != Challenge.shortDeviceId(device.deviceId) ||
                !Challenge.isValidNonce(nonce) ||
                request.durationMinutes !in 1..MAX_MINUTES
            ) {
                return fail(HttpStatusCode.BadRequest, "reto_o_duracion_invalidos")
            }
            val code =
                request.durationMinutes
                    .takeIf { it in HmacCode.ALLOWED_DURATIONS_MINUTES }
                    ?.let { HmacCode.compute(Base64.getUrlDecoder().decode(device.secret), nonce, it) }
            val token =
                UnlockToken.issue(
                    keys.privateKey,
                    device.deviceId,
                    nonce,
                    request.durationMinutes,
                    clock() / 1000,
                )
            reply(UnlockTokenResponse.serializer(), UnlockTokenResponse(token, code))
        }

    private fun signedBy(
        device: Device,
        request: TokenRequest,
    ): Boolean =
        try {
            val spec = X509EncodedKeySpec(Base64.getDecoder().decode(device.publicKey))
            Signature.getInstance("SHA256withECDSA").run {
                initVerify(KeyFactory.getInstance("EC").generatePublic(spec))
                update(authMessage(device.deviceId, request.nonce))
                verify(Base64.getDecoder().decode(request.signature))
            }
        } catch (_: GeneralSecurityException) {
            false
        } catch (_: IllegalArgumentException) {
            false
        }

    private companion object {
        const val MAX_MINUTES = 30
    }
}

/** Cuerpo de la petición, o null tras responder 400. */
internal suspend fun <T> RoutingContext.body(serializer: KSerializer<T>): T? =
    try {
        ApiJson.decodeFromString(serializer, call.receiveText())
    } catch (_: SerializationException) {
        fail(HttpStatusCode.BadRequest, "peticion_invalida")
        null
    }

internal suspend fun <T> RoutingContext.reply(
    serializer: KSerializer<T>,
    value: T,
) {
    call.respondText(ApiJson.encodeToString(serializer, value), ContentType.Application.Json)
}

internal suspend fun RoutingContext.fail(
    status: HttpStatusCode,
    code: String,
) {
    call.respondText("""{"error":"$code"}""", ContentType.Application.Json, status)
}

private suspend fun RoutingContext.notImplemented(phase: String) {
    call.respondText(
        """{"error":"not_implemented","phase":"$phase"}""",
        ContentType.Application.Json,
        HttpStatusCode.NotImplemented,
    )
}
