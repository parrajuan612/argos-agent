package co.intact.argos.agent.identity

import co.intact.argos.agent.audit.AuditDao
import co.intact.argos.agent.audit.AuditEvent
import co.intact.argos.agent.net.AgentApi
import co.intact.argos.agent.net.ApiEndpointPolicy
import co.intact.argos.agent.net.ApiException
import co.intact.argos.agent.net.HeartbeatSender
import co.intact.argos.protocol.ChallengeRequest
import co.intact.argos.protocol.CommandAck
import co.intact.argos.protocol.ReleasesResponse
import co.intact.argos.protocol.WifiSecretsResponse
import co.intact.argos.protocol.ChallengeResponse
import co.intact.argos.protocol.Ed25519
import co.intact.argos.protocol.EnrollRequest
import co.intact.argos.protocol.EnrollResponse
import co.intact.argos.protocol.HeartbeatRequest
import co.intact.argos.protocol.HeartbeatResponse
import co.intact.argos.protocol.PolicyResponse
import co.intact.argos.protocol.TokenRequest
import co.intact.argos.protocol.TokenResponse
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class IdentityManagerTest {
    private var now = 1_000_000L
    private var uptime = 50_000L
    private var boot = 1

    private fun pass(millis: Long) {
        now += millis
        uptime += millis
    }
    private val serverAhead = 480_000L
    private var tokens = 0
    private var rejectHeartbeats = 0
    private var offline = false
    private val beats = mutableListOf<HeartbeatRequest>()
    private var importedSecret: String? = null

    private val store =
        object : IdentityStore {
            override var identity: Identity? = null
            override var pending: PendingEnrollment? = null
            override var serverTime: ServerTime? = null
        }

    private val crypto =
        object : DeviceCrypto {
            override fun ensureKeys(challenge: ByteArray) = Unit

            override fun publicKey() = "pub"

            override fun encryptionKey() = "enc"

            override fun attestation() = emptyList<String>()

            override fun sign(data: ByteArray) = "firma"

            override fun importUnlockSecret(encrypted: String) {
                importedSecret = encrypted
            }

            override fun unlockMac(): ((ByteArray) -> ByteArray)? = null

            override fun decrypt(encrypted: String) = encrypted.toByteArray()
        }

    private val api =
        object : AgentApi {
            override fun enroll(request: EnrollRequest): EnrollResponse {
                if (offline) throw IOException("sin red")
                val key = Ed25519.encodeKey(Ed25519.generate().publicKey)
                return EnrollResponse("dev-1a2b3c4d", "t_demo", key, "sobre", now + serverAhead)
            }

            override fun challenge(request: ChallengeRequest) = ChallengeResponse("n")

            override fun token(request: TokenRequest) =
                TokenResponse("jwt-${++tokens}", now + serverAhead + 900_000, now + serverAhead)

            override fun heartbeat(
                token: String,
                request: HeartbeatRequest,
            ): HeartbeatResponse {
                if (offline) throw IOException("sin red")
                if (rejectHeartbeats-- > 0) throw ApiException(401, "no")
                beats += request
                return HeartbeatResponse(now + serverAhead)
            }

            override fun policy(token: String): PolicyResponse = PolicyResponse("firmada")

            override fun wifiSecrets(token: String) = WifiSecretsResponse("firmado")

            override fun releases(
                token: String,
                channel: String,
            ) = ReleasesResponse(emptyList())

            override fun download(
                token: String,
                url: String,
                to: java.io.File,
            ) = Unit


            override fun ack(
                token: String,
                commandId: String,
                ack: CommandAck,
            ) = ack
        }

    private val manager =
        IdentityManager(
            store = store,
            crypto = crypto,
            api = { api },
            hardware = { IdentityManager.Hardware("S1", "pda") },
            audit = { _, _ -> },
            clock = { now },
            monotonic = { uptime },
            bootCount = { boot },
        )

    private val request = PendingEnrollment("token", "http://localhost:8080")

    private val dao =
        object : AuditDao {
            val events = mutableListOf(AuditEvent(1, 5, "STATE_CHANGED", "local", "x", "ok"))

            override suspend fun insert(event: AuditEvent) = 0L

            override suspend fun recent(limit: Int) = events

            override suspend fun pendingUpload(limit: Int): List<AuditEvent> {
                val pending = events.filterNot { it.uploaded }
                yield() // como la base real, cede el hilo: otro latido podría colarse aquí
                return pending
            }

            override suspend fun markUploaded(ids: List<Long>) {
                events.replaceAll { if (it.id in ids) it.copy(uploaded = true) else it }
            }

            override suspend fun deleteOlderThan(before: Long) = 0

            override suspend fun countByType(type: String) = 0
        }

    private val sender = HeartbeatSender(manager, dao, { api }, { HeartbeatRequest("KIOSK", "0.1.0") })

    @Test
    fun enrolarGuardaLaIdentidadElSecretoYLaHoraDelServidor() {
        store.pending = request
        manager.enroll(request)
        assertEquals("dev-1a2b3c4d", manager.identity?.deviceId)
        assertEquals("sobre", importedSecret)
        assertNull(store.pending)
        assertEquals(now + serverAhead, manager.serverNow())
    }

    @Test
    fun cambiarElRelojDelEquipoNoMueveLaHoraDelServidor() {
        manager.enroll(request)
        val expected = now + serverAhead
        now -= 600_000
        assertEquals(expected, manager.serverNow())
    }

    @Test
    fun trasReiniciarSeUsaLaDiferenciaDeReloj() {
        manager.enroll(request)
        boot = 2
        uptime = 1_000
        now += 60_000
        assertEquals(now + serverAhead, manager.serverNow())
    }

    @Test
    fun sinRedNoQuedaEnrolado() {
        offline = true
        assertThrows(IOException::class.java) { manager.enroll(request) }
        assertNull(manager.identity)
    }

    @Test
    fun elTokenSeReutilizaYSeRenuevaAntesDeVencer() {
        assertThrows(NotEnrolledException::class.java) { manager.token() }
        manager.enroll(request)
        assertEquals("jwt-1", manager.token().value)
        pass(13 * 60_000L)
        assertEquals("jwt-1", manager.token().value)
        pass(90_000)
        assertEquals("jwt-2", manager.token().value)
    }

    @Test
    fun elLatidoSubeLaAuditoriaPendienteUnaSolaVez() =
        runTest {
            manager.enroll(request)
            sender.send()
            sender.send()
            assertEquals(1, beats.first().events.size)
            assertTrue(beats.last().events.isEmpty())
        }

    @Test
    fun dosLatidosALaVezNoSubenDosVecesLosMismosEventos() =
        runTest {
            manager.enroll(request)
            listOf(launch { sender.send() }, launch { sender.send() }).joinAll()
            assertEquals(1, beats.sumOf { it.events.size })
        }

    @Test
    fun siElLatidoFallaLaAuditoriaSigueEnCola() =
        runTest {
            manager.enroll(request)
            offline = true
            assertTrue(runCatching { sender.send() }.isFailure)
            assertEquals(1, dao.pendingUpload(10).size)
        }

    @Test
    fun conUnTokenRechazadoPideOtroYReintenta() =
        runTest {
            manager.enroll(request)
            manager.token()
            rejectHeartbeats = 1
            sender.send()
            assertEquals(2, tokens)
            assertEquals(1, beats.size)
        }

    @Test
    fun fueraDeLocalhostSeExigeHttpsConDosPines() {
        val strict = ApiEndpointPolicy(emptyList(), allowLocalCleartext = false)
        assertThrows(IOException::class.java) { strict.client("http://localhost:8080") }
        assertThrows(IOException::class.java) { strict.client("https://api.intact.co") }
        ApiEndpointPolicy(emptyList(), allowLocalCleartext = true).client("http://localhost:8080")
        val pin = "sha256/AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="
        ApiEndpointPolicy(listOf(pin, pin), allowLocalCleartext = false).client("https://api.intact.co")
    }
}
