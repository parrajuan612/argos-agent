package co.intact.argos.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class HmacCodeTest {
    private val secret = ByteArray(32) { it.toByte() }
    private val mac: (ByteArray) -> ByteArray = { HmacCode.hmacSha256(secret, it) }

    @Test
    fun truncadoHotpConVectorRfc4226() {
        // RFC 4226 apéndice D: HMAC-SHA1 de contador 0 → 1284755224 → 6 dígitos 755224. Mismo truncado, 8 dígitos.
        val hmac = "cc93cf18508d94934c64b65d8ba7667fb7cde4b0".chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        assertEquals("84755224", HmacCode.compute({ hmac }, "X", 15))
    }

    @Test
    fun codigoTieneOchoDigitosYEsDeterminista() {
        val code = HmacCode.compute(secret, "K7Q2MX", 30)
        assertEquals(8, code.length)
        assertTrue(code.all(Char::isDigit))
        assertEquals(code, HmacCode.compute(secret, "K7Q2MX", 30))
    }

    @Test
    fun matchDevuelveLaDuracionCodificada() {
        assertEquals(15, HmacCode.match(mac, "K7Q2MX", HmacCode.compute(secret, "K7Q2MX", 15), 30))
        assertEquals(30, HmacCode.match(mac, "K7Q2MX", HmacCode.compute(secret, "K7Q2MX", 30), 30))
    }

    @Test
    fun aceptaEspaciosYGuionesAlDigitar() {
        val code = HmacCode.compute(secret, "K7Q2MX", 30)
        assertEquals(30, HmacCode.match(mac, "K7Q2MX", "${code.take(4)} ${code.drop(4)}", 30))
    }

    @Test
    fun codigoDeOtroNonceOSecretoNoCoincide() {
        assertNull(HmacCode.match(mac, "K7Q2MX", HmacCode.compute(secret, "ZZZZZZ", 30), 30))
        assertNull(HmacCode.match(mac, "K7Q2MX", HmacCode.compute(ByteArray(32), "K7Q2MX", 30), 30))
        assertNull(HmacCode.match(mac, "K7Q2MX", "1234", 30))
    }

    @Test
    fun respetaElMaximoDeLaPolitica() {
        assertNull(HmacCode.match(mac, "K7Q2MX", HmacCode.compute(secret, "K7Q2MX", 30), maxDurationMinutes = 20))
    }
}
