package co.intact.argos.mock

import co.intact.argos.protocol.ApiJson
import co.intact.argos.protocol.Command
import co.intact.argos.protocol.CommandAck
import co.intact.argos.protocol.CommandRequest
import co.intact.argos.protocol.CommandResponse
import co.intact.argos.protocol.CommandStatus
import co.intact.argos.protocol.CommandType
import co.intact.argos.protocol.DevKeys
import co.intact.argos.protocol.DeviceJwt
import co.intact.argos.protocol.HeartbeatRequest
import co.intact.argos.protocol.HeartbeatResponse
import co.intact.argos.protocol.License
import co.intact.argos.protocol.Policy
import co.intact.argos.protocol.PolicyResponse
import co.intact.argos.protocol.ReleaseManifest
import co.intact.argos.protocol.ReleasesResponse
import co.intact.argos.protocol.SecretEnvelope
import co.intact.argos.protocol.SignedDocument
import co.intact.argos.protocol.WifiSecrets
import co.intact.argos.protocol.WifiSecretsResponse
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readRawBytes
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlinx.serialization.KSerializer
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val NOW = 1_800_000_000_000L

class ManagementTest {
    private val keys = DevKeys.generate()
    private val store =
        MockStore().apply {
            putDevice(Device("dev-1a2b3c4d", "t_demo", "pub", "enc", "secreto"))
            putDevice(Device("dev-99999999", "t_demo", "pub", "enc", "secreto"))
        }

    private fun server(block: suspend HttpClient.() -> Unit) =
        testApplication {
            application { module(keys, store, clock = { NOW }, leaseMillis = 60_000) }
            client.block()
        }

    private fun bearer(deviceId: String = "dev-1a2b3c4d"): String {
        val now = NOW / 1000
        return "Bearer " + DeviceJwt.issue(keys.privateKey, DeviceJwt.Claims(deviceId, "t_demo", now, now + 900))
    }

    private suspend fun HttpClient.beat(): HeartbeatResponse {
        val response =
            post("/agent/v1/heartbeat") {
                header(HttpHeaders.Authorization, bearer())
                setBody(ApiJson.encodeToString(HeartbeatRequest.serializer(), HeartbeatRequest("KIOSK", "0.1.0")))
            }
        return ApiJson.decodeFromString(HeartbeatResponse.serializer(), response.bodyAsText())
    }

    private suspend fun HttpClient.send(request: CommandRequest): HttpResponse =
        post("/admin/v1/devices/dev-1a2b3c4d/commands") {
            setBody(ApiJson.encodeToString(CommandRequest.serializer(), request))
        }

    private suspend fun HttpClient.ack(
        id: String,
        deviceId: String,
    ): HttpResponse =
        post("/agent/v1/commands/$id/ack") {
            header(HttpHeaders.Authorization, bearer(deviceId))
            setBody(ApiJson.encodeToString(CommandAck.serializer(), CommandAck(CommandStatus.DONE)))
        }

    private fun <T> open(
        type: String,
        serializer: KSerializer<T>,
        document: String,
    ): T = assertNotNull(SignedDocument.verify(listOf(keys.publicKey), type, serializer, document))

    @Test
    fun elLatidoRenuevaLaLicencia() =
        server {
            val license = open(SignedDocument.LICENSE, License.serializer(), assertNotNull(beat().license))
            assertEquals("dev-1a2b3c4d", license.deviceId)
            assertEquals(NOW + 60_000, license.expiresAt)
        }

    @Test
    fun laContrasenaWifiSoloLaDescifraElEquipoYSoloSiLaPideLaPolitica() =
        server {
            val rsa = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            val encryptionKey = Base64.getEncoder().encodeToString(rsa.public.encoded)
            store.putDevice(Device("dev-1a2b3c4d", "t_demo", "pub", encryptionKey, "secreto"))
            val policy =
                Policy(
                    0,
                    kiosk = Policy.Kiosk("app", listOf("app")),
                    wifi = listOf(Policy.Wifi("Bodega", "WPA2", "ref1")),
                )
            assertEquals(
                HttpStatusCode.OK,
                put("/admin/v1/tenants/t_demo/policy") {
                    setBody(ApiJson.encodeToString(Policy.serializer(), policy))
                }.status,
            )
            put("/admin/v1/tenants/t_demo/wifi-secrets/ref1") { setBody("""{"password":"clave-secreta"}""") }
            put("/admin/v1/tenants/t_demo/wifi-secrets/sin-uso") { setBody("""{"password":"otra"}""") }

            val response = get("/agent/v1/wifi-secrets") { header(HttpHeaders.Authorization, bearer()) }
            val document =
                open(
                    SignedDocument.WIFI,
                    WifiSecrets.serializer(),
                    ApiJson.decodeFromString(WifiSecretsResponse.serializer(), response.bodyAsText()).secrets,
                )
            assertEquals("dev-1a2b3c4d", document.deviceId)
            assertEquals(setOf("ref1"), document.secrets.keys)
            val cipher = Cipher.getInstance(SecretEnvelope.TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, rsa.private, SecretEnvelope.oaepSpec())
            assertEquals(
                "clave-secreta",
                String(cipher.doFinal(Base64.getDecoder().decode(document.secrets.getValue("ref1")))),
            )
        }

    @Test
    fun publicaUnaVersionFirmadaYSirveElApkPorSuHash() =
        server {
            val apk = "contenido-del-apk".toByteArray()
            val cert = "AB".repeat(32)
            val published =
                put(
                    "/admin/v1/releases/canary?package=com.app&versionCode=7&versionName=1.7&certSha256=$cert&rollout=50",
                ) {
                    setBody(apk)
                }
            assertEquals(HttpStatusCode.OK, published.status)
            val response = get("/agent/v1/releases?channel=canary") { header(HttpHeaders.Authorization, bearer()) }
            val manifest =
                open(
                    SignedDocument.RELEASE,
                    ReleaseManifest.serializer(),
                    ApiJson.decodeFromString(ReleasesResponse.serializer(), response.bodyAsText()).releases.single(),
                )
            assertEquals(7, manifest.versionCode)
            assertEquals(50, manifest.rollout)
            assertEquals(cert, manifest.signingCertSha256)
            val expected = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
            assertEquals(expected, manifest.sha256)
            val download = get(manifest.url) { header(HttpHeaders.Authorization, bearer()) }
            assertEquals(apk.toList(), download.readRawBytes().toList())
            // Otro canal no lo ve.
            val stable = get("/agent/v1/releases?channel=stable") { header(HttpHeaders.Authorization, bearer()) }
            assertTrue(ApiJson.decodeFromString(ReleasesResponse.serializer(), stable.bodyAsText()).releases.isEmpty())
        }

    @Test
    fun rechazaUnaVersionMalDefinida() =
        server {
            val cert = "AB".repeat(32)
            assertEquals(
                HttpStatusCode.BadRequest,
                put(
                    "/admin/v1/releases/stable?package=com.app&versionCode=1&certSha256=zz",
                ) {
                    setBody("x")
                }.status,
            )
            assertEquals(
                HttpStatusCode.BadRequest,
                put("/admin/v1/releases/stable?package=com.app&certSha256=$cert") {
                    setBody("x")
                }.status,
            )
            assertEquals(
                HttpStatusCode.BadRequest,
                put(
                    "/admin/v1/releases/stable?package=com.app&versionCode=1&certSha256=$cert&rollout=101",
                ) {
                    setBody("x")
                }.status,
            )
        }

    @Test
    fun laPoliticaConRedWifiSinReferenciaSeRechaza() =
        server {
            val policy =
                Policy(0, kiosk = Policy.Kiosk("app", listOf("app")), wifi = listOf(Policy.Wifi("Bodega", "WPA2", "")))
            assertEquals(
                HttpStatusCode.BadRequest,
                put("/admin/v1/tenants/t_demo/policy") {
                    setBody(ApiJson.encodeToString(Policy.serializer(), policy))
                }.status,
            )
        }

    @Test
    fun elComandoLlegaFirmadoHastaQueSeConfirma() =
        server {
            val created = send(CommandRequest(CommandType.LOCK, message = "Pago pendiente"))
            val id = ApiJson.decodeFromString(CommandResponse.serializer(), created.bodyAsText()).id
            val command = open(SignedDocument.COMMAND, Command.serializer(), beat().commands.single())
            assertEquals(CommandType.LOCK, command.type)
            assertEquals("dev-1a2b3c4d", command.deviceId)
            // Otro equipo no puede confirmarlo.
            assertEquals(HttpStatusCode.NotFound, ack(id, "dev-99999999").status)
            assertEquals(1, beat().commands.size)
            assertEquals(HttpStatusCode.OK, ack(id, "dev-1a2b3c4d").status)
            assertTrue(beat().commands.isEmpty())
            assertEquals(CommandStatus.DONE, store.command(id)?.ack?.status)
        }

    @Test
    fun wipeExigeRepetirElIdYElMantenimientoTieneTope() =
        server {
            assertEquals(HttpStatusCode.BadRequest, send(CommandRequest(CommandType.WIPE)).status)
            assertEquals(HttpStatusCode.OK, send(CommandRequest(CommandType.WIPE, confirm = "dev-1a2b3c4d")).status)
            val tooLong = CommandRequest(CommandType.START_MAINTENANCE, durationMinutes = 31)
            assertEquals(HttpStatusCode.BadRequest, send(tooLong).status)
        }

    @Test
    fun laPoliticaSaleFirmadaYConVersionCreciente() =
        server {
            val auth = bearer()
            val empty = get("/agent/v1/policy") { header(HttpHeaders.Authorization, auth) }
            assertEquals(HttpStatusCode.NotFound, empty.status)
            assertNull(store.policy("t_demo"))
            val kiosk = Policy.Kiosk("com.vault.argos", listOf("com.vault.argos"))
            val body = ApiJson.encodeToString(Policy.serializer(), Policy(version = 99, kiosk = kiosk))
            repeat(2) { put("/admin/v1/tenants/t_demo/policy") { setBody(body) } }
            val response = get("/agent/v1/policy") { header(HttpHeaders.Authorization, auth) }
            val signed = ApiJson.decodeFromString(PolicyResponse.serializer(), response.bodyAsText()).policy
            val policy = open(SignedDocument.POLICY, Policy.serializer(), signed)
            assertEquals(2, policy.version)
            assertEquals("t_demo", policy.tenantId)
            assertEquals(2, beat().policyVersion)
        }

    @Test
    fun unaPoliticaSinLaAppPermitidaSeRechaza() =
        server {
            val kiosk = Policy.Kiosk("com.vault.argos", emptyList())
            val body = ApiJson.encodeToString(Policy.serializer(), Policy(version = 1, kiosk = kiosk))
            val response = put("/admin/v1/tenants/t_demo/policy") { setBody(body) }
            assertEquals(HttpStatusCode.BadRequest, response.status)
        }

    @Test
    fun sinTokenDeEquipoNoHayPolitica() =
        server {
            assertEquals(HttpStatusCode.Unauthorized, get("/agent/v1/policy").status)
        }
}
