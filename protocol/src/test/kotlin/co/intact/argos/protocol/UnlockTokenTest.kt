package co.intact.argos.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class UnlockTokenTest {
    private val server = Ed25519.generate()
    private val other = Ed25519.generate()
    private val now = 1_800_000_000L
    private val device = "dev-1a2b3c4d"
    private val nonce = "K7Q2MX"

    private fun issue(
        key: ByteArray = server.privateKey,
        deviceId: String = device,
        n: String = nonce,
        duration: Int = 30,
        at: Long = now,
    ) = UnlockToken.issue(key, deviceId, n, duration, at)

    private fun verify(
        text: String,
        at: Long = now + 60,
        keys: List<ByteArray> = listOf(server.publicKey),
    ) = UnlockToken.verify(text, keys, device, nonce, maxDurationMinutes = 30, nowSeconds = at)

    private fun rejection(result: UnlockVerification) = (result as UnlockVerification.Rejected).reason

    @Test
    fun tokenValidoSeAcepta() {
        val result = verify(issue())
        assertIs<UnlockVerification.Accepted>(result)
        assertEquals(30, result.token.durationMinutes)
        assertTrue(issue().startsWith("ARGOS1."))
    }

    @Test
    fun aceptaLaLlaveSiguienteDuranteLaRotacion() {
        assertIs<UnlockVerification.Accepted>(
            verify(issue(key = other.privateKey), keys = listOf(server.publicKey, other.publicKey)),
        )
    }

    @Test
    fun firmaDeOtraLlaveSeRechaza() {
        assertEquals(UnlockRejection.BAD_SIGNATURE, rejection(verify(issue(key = other.privateKey))))
    }

    @Test
    fun payloadAlteradoSeRechaza() {
        val parts = issue().split('.')
        val tampered =
            Base64Url.encode(
                Base64Url
                    .decode(parts[1])!!
                    .toString(Charsets.UTF_8)
                    .replace("30", "99")
                    .toByteArray(),
            )
        assertEquals(UnlockRejection.BAD_SIGNATURE, rejection(verify("${parts[0]}.$tampered.${parts[2]}")))
    }

    @Test
    fun vencidoSeRechaza() {
        assertEquals(UnlockRejection.EXPIRED, rejection(verify(issue(), at = now + 10 * 60 + 1)))
    }

    @Test
    fun emitidoEnElFuturoSeRechaza() {
        assertEquals(UnlockRejection.NOT_YET_VALID, rejection(verify(issue(at = now + 3600), at = now)))
    }

    @Test
    fun otroDispositivoUOtroNonceSeRechazan() {
        assertEquals(UnlockRejection.WRONG_DEVICE, rejection(verify(issue(deviceId = "dev-ffffffff"))))
        assertEquals(UnlockRejection.WRONG_NONCE, rejection(verify(issue(n = "ZZZZZZ"))))
    }

    @Test
    fun duracionMayorAlMaximoSeRechaza() {
        assertEquals(UnlockRejection.BAD_DURATION, rejection(verify(issue(duration = 31))))
    }

    @Test
    fun textoMalformadoSeRechaza() {
        listOf("", "hola", "ARGOS1.x", "OTRO.a.b", "ARGOS1.@@.@@").forEach {
            assertEquals(UnlockRejection.MALFORMED, rejection(verify(it)), it)
        }
    }
}
