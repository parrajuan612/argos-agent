package co.intact.argos.agent.wifi

import co.intact.argos.agent.net.AgentApi
import co.intact.argos.protocol.ChallengeRequest
import co.intact.argos.protocol.CommandAck
import co.intact.argos.protocol.Ed25519
import co.intact.argos.protocol.EnrollRequest
import co.intact.argos.protocol.HeartbeatRequest
import co.intact.argos.protocol.TokenRequest
import co.intact.argos.protocol.Policy
import co.intact.argos.protocol.SignedDocument
import co.intact.argos.protocol.WifiSecrets
import co.intact.argos.protocol.WifiSecretsResponse
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WifiSyncTest {
    private val server = Ed25519.generate()
    private var version = 3L
    private var wifi = listOf(Policy.Wifi("Bodega", "WPA2", "ref1"))
    private var secretsDoc: String? = null
    private var offline = false
    private var fetches = 0
    private var configureOk = true
    private val configured = mutableListOf<Triple<String, String, String?>>()
    private val audit = mutableListOf<String>()
    private val store =
        object : WifiStore {
            override var appliedVersion = 0L
        }

    private fun document(
        device: String = "dev-1",
        tenant: String = "t1",
        key: ByteArray = server.privateKey,
        type: String = SignedDocument.WIFI,
        secrets: Map<String, String> = mapOf("ref1" to "cifrada:clave-secreta"),
    ) = SignedDocument.issue(key, type, WifiSecrets.serializer(), WifiSecrets(device, tenant, secrets))

    private val api =
        object : AgentApi {
            override fun enroll(request: EnrollRequest) = error("no se usa")

            override fun challenge(request: ChallengeRequest) = error("no se usa")

            override fun token(request: TokenRequest) = error("no se usa")

            override fun heartbeat(
                token: String,
                request: HeartbeatRequest,
            ) = error("no se usa")

            override fun policy(token: String) = error("no se usa")

            override fun releases(
                token: String,
                channel: String,
            ) = error("no se usa")

            override fun download(
                token: String,
                url: String,
                to: java.io.File,
            ) = error("no se usa")

            override fun ack(
                token: String,
                commandId: String,
                ack: CommandAck,
            ) = error("no se usa")

            override fun wifiSecrets(token: String): WifiSecretsResponse {
                fetches++
                if (offline) throw IOException("sin red")
                return WifiSecretsResponse(secretsDoc.orEmpty())
            }
        }

    private fun sync() =
        WifiSync(
            store = store,
            policy = { Policy(version, kiosk = Policy.Kiosk("app", listOf("app")), wifi = wifi) },
            api = { api },
            token = { "jwt" },
            serverKeys = { listOf(server.publicKey) },
            deviceId = { "dev-1" },
            tenantId = { "t1" },
            decrypt = { it.removePrefix("cifrada:").toByteArray() },
            configurator = { ssid, sec, pass ->
                configured += Triple(ssid, sec, pass)
                configureOk
            },
            audit = { detail, _ -> audit += detail },
        )

    @Test
    fun descifraYConfiguraLaRedYNoRepiteLaMismaVersion() {
        secretsDoc = document()
        val sync = sync()
        sync.sync()
        assertEquals(listOf(Triple("Bodega", "WPA2", "clave-secreta")), configured)
        assertEquals(3L, store.appliedVersion)
        sync.sync()
        assertEquals(1, fetches)
    }

    @Test
    fun redAbiertaNoPideContrasenas() {
        wifi = listOf(Policy.Wifi("Invitados", "OPEN", ""))
        sync().sync()
        assertEquals(0, fetches)
        assertEquals(listOf(Triple("Invitados", "OPEN", null)), configured)
    }

    @Test
    fun descartaContrasenasDeOtroEquipoClienteOFirmaAjena() {
        listOf(document(device = "dev-2"), document(tenant = "t2"), document(key = Ed25519.generate().privateKey), document(type = SignedDocument.POLICY)).forEach {
            secretsDoc = it
            sync().sync()
        }
        assertTrue(configured.isEmpty())
        assertEquals(0L, store.appliedVersion)
        assertEquals(4, audit.size)
    }

    @Test
    fun sinRedReintentaEnElSiguienteLatido() {
        secretsDoc = document()
        offline = true
        val sync = sync()
        sync.sync()
        assertTrue(configured.isEmpty())
        offline = false
        sync.sync()
        assertEquals(1, configured.size)
    }

    @Test
    fun siFaltaLaContrasenaOElSistemaNoLaGuardaNoSeDaPorAplicada() {
        secretsDoc = document(secrets = emptyMap())
        sync().sync()
        assertEquals(0L, store.appliedVersion)
        secretsDoc = document()
        configureOk = false
        sync().sync()
        assertEquals(0L, store.appliedVersion)
    }
}
