package co.intact.argos.mock

import co.intact.argos.protocol.ApiJson
import co.intact.argos.protocol.ChallengeRequest
import co.intact.argos.protocol.ChallengeResponse
import co.intact.argos.protocol.DevKeys
import co.intact.argos.protocol.DeviceJwt
import co.intact.argos.protocol.EnrollRequest
import co.intact.argos.protocol.EnrollResponse
import co.intact.argos.protocol.EnrollmentTokenRequest
import co.intact.argos.protocol.EnrollmentTokenResponse
import co.intact.argos.protocol.HeartbeatRequest
import co.intact.argos.protocol.SecretEnvelope
import co.intact.argos.protocol.TokenRequest
import co.intact.argos.protocol.TokenResponse
import co.intact.argos.protocol.UnlockTokenRequest
import co.intact.argos.protocol.authMessage
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlinx.serialization.KSerializer
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import javax.crypto.Cipher
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MockServerTest {
    private val keys = DevKeys.generate()
    private val store = MockStore()
    private val device = keyPair("EC", 256)
    private val encryption = keyPair("RSA", 2048)

    @Test
    fun enrolaAutenticaYRecibeElLatido() =
        testApplication {
            application { module(keys, store) }
            val enrolled = client.enroll(client.ticket())

            val cipher = Cipher.getInstance(SecretEnvelope.TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, encryption.private, SecretEnvelope.oaepSpec())
            assertEquals(32, cipher.doFinal(Base64.getDecoder().decode(enrolled.encryptedSecret)).size)

            val token = client.authenticate(enrolled.deviceId)
            val claims = DeviceJwt.verify(keys.publicKey, token.token, System.currentTimeMillis() / 1000)
            assertEquals(enrolled.deviceId, assertNotNull(claims).sub)

            val beat =
                client.post("/agent/v1/heartbeat") {
                    header(HttpHeaders.Authorization, "Bearer ${token.token}")
                    setBody(json(HeartbeatRequest.serializer(), HeartbeatRequest("KIOSK", "0.1.0")))
                }
            assertEquals(HttpStatusCode.OK, beat.status)
            assertEquals("KIOSK", store.device(enrolled.deviceId)?.lastState)
        }

    @Test
    fun elTokenDeEnrolamientoNoSirveParaOtroEquipo() =
        testApplication {
            application { module(keys, store) }
            val ticket = client.ticket()
            val first = client.enroll(ticket)
            // El mismo equipo puede repetir (perdió la respuesta); otro no.
            assertEquals(first.deviceId, client.enroll(ticket).deviceId)
            val other = client.enrollResponse(ticket, keyPair("EC", 256))
            assertEquals(HttpStatusCode.Forbidden, other.status)
        }

    @Test
    fun sinFirmaValidaNoHayToken() =
        testApplication {
            application { module(keys, store) }
            val id = client.enroll(client.ticket()).deviceId
            val nonce = client.nonce(id)
            val response =
                client.post("/agent/v1/auth/token") {
                    setBody(
                        json(TokenRequest.serializer(), TokenRequest(id, nonce, sign(id, nonce, keyPair("EC", 256)))),
                    )
                }
            assertEquals(HttpStatusCode.Unauthorized, response.status)
            val beat = client.post("/agent/v1/heartbeat") { header(HttpHeaders.Authorization, "Bearer basura") }
            assertEquals(HttpStatusCode.Unauthorized, beat.status)
        }

    @Test
    fun emiteTokenDeDesbloqueoSoloParaElRetoDelEquipo() =
        testApplication {
            application { module(keys, store) }
            val id = client.enroll(client.ticket()).deviceId

            suspend fun unlock(challenge: String) =
                client.post("/admin/v1/devices/$id/unlock-token") {
                    setBody(json(UnlockTokenRequest.serializer(), UnlockTokenRequest(challenge)))
                }
            val ok = unlock("${id.takeLast(4).uppercase()}-K7Q2MX")
            assertEquals(HttpStatusCode.OK, ok.status)
            assertTrue("ARGOS1." in ok.bodyAsText())
            assertEquals(HttpStatusCode.BadRequest, unlock("ZZZZ-K7Q2MX").status)
        }

    @Test
    fun lasRutasDeFasesPosterioresRespondenNoImplementado() =
        testApplication {
            application { module(keys, store) }
            assertEquals(HttpStatusCode.NotImplemented, client.get("/agent/v1/releases").status)
        }

    private suspend fun HttpClient.ticket(): String {
        val response =
            post("/admin/v1/enrollment-tokens") {
                setBody(json(EnrollmentTokenRequest.serializer(), EnrollmentTokenRequest("t_demo")))
            }
        return parse(EnrollmentTokenResponse.serializer(), response).enrollmentToken
    }

    private suspend fun HttpClient.enrollResponse(
        ticket: String,
        key: KeyPair = device,
    ): HttpResponse =
        post("/agent/v1/enroll") {
            setBody(
                json(
                    EnrollRequest.serializer(),
                    EnrollRequest(ticket, base64(key.public.encoded), base64(encryption.public.encoded)),
                ),
            )
        }

    private suspend fun HttpClient.enroll(ticket: String) = parse(EnrollResponse.serializer(), enrollResponse(ticket))

    private suspend fun HttpClient.nonce(deviceId: String): String {
        val response =
            post("/agent/v1/auth/challenge") {
                setBody(json(ChallengeRequest.serializer(), ChallengeRequest(deviceId)))
            }
        return parse(ChallengeResponse.serializer(), response).nonce
    }

    private suspend fun HttpClient.authenticate(deviceId: String): TokenResponse {
        val nonce = nonce(deviceId)
        val response =
            post("/agent/v1/auth/token") {
                setBody(json(TokenRequest.serializer(), TokenRequest(deviceId, nonce, sign(deviceId, nonce, device))))
            }
        return parse(TokenResponse.serializer(), response)
    }

    private fun sign(
        deviceId: String,
        nonce: String,
        key: KeyPair,
    ): String =
        Signature.getInstance("SHA256withECDSA").run {
            initSign(key.private)
            update(authMessage(deviceId, nonce))
            base64(sign())
        }

    private fun keyPair(
        algorithm: String,
        size: Int,
    ): KeyPair = KeyPairGenerator.getInstance(algorithm).apply { initialize(size) }.generateKeyPair()

    private fun base64(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)

    private fun <T> json(
        serializer: KSerializer<T>,
        value: T,
    ) = ApiJson.encodeToString(serializer, value)

    private suspend fun <T> parse(
        serializer: KSerializer<T>,
        response: HttpResponse,
    ): T = ApiJson.decodeFromString(serializer, response.bodyAsText())
}
