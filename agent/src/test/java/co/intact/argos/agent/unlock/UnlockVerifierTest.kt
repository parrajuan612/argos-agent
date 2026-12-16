package co.intact.argos.agent.unlock

import co.intact.argos.agent.state.MaintenanceVia
import co.intact.argos.protocol.Ed25519
import co.intact.argos.protocol.HmacCode
import co.intact.argos.protocol.UnlockToken
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UnlockVerifierTest {
    private val keys = Ed25519.generate()
    private val secret = ByteArray(32) { it.toByte() }
    private var now = 1_800_000_000_000L
    private var nonces = 0
    private var serverOffset = 0L
    private val audit = mutableListOf<String>()
    private val store =
        object : UnlockStore {
            var state = UnlockState()

            override fun load() = state

            override fun save(state: UnlockState) {
                this.state = state
            }
        }

    private val verifier =
        UnlockVerifier(
            store = store,
            deviceId = { DEVICE },
            publicKeys = { listOf(keys.publicKey) },
            mac = { { data -> HmacCode.hmacSha256(secret, data) } },
            maxMinutes = { 30 },
            audit = { detail, result -> audit += "$result $detail" },
            clock = { now },
            newNonce = { "AAAAA${2 + nonces++}" },
            serverClock = { now + serverOffset },
        )

    private fun token(nonce: String = verifier.currentNonce()) =
        UnlockToken.issue(keys.privateKey, DEVICE, nonce, 30, now / 1000)

    private fun goodCode(minutes: Int = 15) = HmacCode.compute(secret, verifier.currentNonce(), minutes)

    private fun badCode(): String {
        val valid = HmacCode.ALLOWED_DURATIONS_MINUTES.map { goodCode(it) }
        return (0..9).map { "0000000$it" }.first { it !in valid }
    }

    @Test
    fun qrValidoSeAceptaUnaSolaVez() {
        val text = token()
        assertEquals(UnlockResult.Accepted(30, MaintenanceVia.SIGNED_QR), verifier.submitQr(text))
        assertEquals(UnlockResult.Rejected("WRONG_NONCE"), verifier.submitQr(text))
    }

    @Test
    fun qrVencidoSeRechaza() {
        val text = token()
        now += 11 * 60_000
        assertTrue(verifier.submitQr(text) is UnlockResult.Rejected)
    }

    @Test
    fun conElRelojAtrasadoValeLaHoraDelServidor() {
        val issuedByServer =
            UnlockToken.issue(keys.privateKey, DEVICE, verifier.currentNonce(), 30, now / 1000 + 8 * 60)
        assertEquals(UnlockResult.Rejected("NOT_YET_VALID"), verifier.submitQr(issuedByServer))
        serverOffset = 8 * 60_000L
        assertEquals(UnlockResult.Accepted(30, MaintenanceVia.SIGNED_QR), verifier.submitQr(issuedByServer))
    }

    @Test
    fun elNonceSeRenuevaAlVencer() {
        val first = verifier.currentNonce()
        now += 9 * 60_000
        assertEquals(first, verifier.currentNonce())
        now += 2 * 60_000
        assertNotEquals(first, verifier.currentNonce())
    }

    @Test
    fun codigoValidoDaSuDuracion() {
        assertEquals(UnlockResult.Accepted(15, MaintenanceVia.HMAC_CODE), verifier.submitCode(goodCode()))
    }

    @Test
    fun cincoCodigosFallidosObliganAEsperarYLaEsperaSeDuplica() {
        repeat(4) { assertEquals(UnlockResult.Rejected("NO_COINCIDE"), verifier.submitCode(badCode())) }
        assertEquals(UnlockResult.LockedOut(15 * 60_000L), verifier.submitCode(badCode()))
        assertTrue(verifier.submitCode(goodCode()) is UnlockResult.LockedOut)
        assertTrue(verifier.submitQr(token()) is UnlockResult.LockedOut)

        now += 15 * 60_000
        repeat(4) { verifier.submitCode(badCode()) }
        assertEquals(UnlockResult.LockedOut(30 * 60_000L), verifier.submitCode(badCode()))
    }

    @Test
    fun unCodigoIncompletoNoCuentaComoIntento() {
        repeat(10) { verifier.submitCode("123") }
        assertEquals(0L, verifier.lockoutRemainingMillis())
    }

    @Test
    fun todoIntentoQuedaAuditado() {
        verifier.submitCode(badCode())
        verifier.submitQr("basura")
        verifier.submitCode(goodCode())
        assertEquals(3, audit.size)
    }

    private companion object {
        const val DEVICE = "dev-1a2b3c4d"
    }
}
