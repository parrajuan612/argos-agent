package co.intact.argos.protocol

import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Código numérico de respaldo (SDD §6.3): 8 dígitos = HMAC-SHA256(secretoDispositivo, "nonce:duración"),
 * truncado como HOTP (RFC 4226 §5.3). Duraciones fijas {15, 30} min: el agente prueba ambas.
 * El agente calcula el HMAC dentro de Android Keystore (llave no exportable), por eso la variante con `mac`.
 */
object HmacCode {
    const val DIGITS = 8
    val ALLOWED_DURATIONS_MINUTES = listOf(15, 30)
    private const val MODULO = 100_000_000

    fun message(
        nonce: String,
        durationMinutes: Int,
    ): ByteArray = "$nonce:$durationMinutes".toByteArray(Charsets.US_ASCII)

    fun compute(
        mac: (ByteArray) -> ByteArray,
        nonce: String,
        durationMinutes: Int,
    ): String = truncate(mac(message(nonce, durationMinutes)))

    /** Para la CLI y el servidor, que tienen el secreto en claro. */
    fun compute(
        secret: ByteArray,
        nonce: String,
        durationMinutes: Int,
    ): String = compute({ hmacSha256(secret, it) }, nonce, durationMinutes)

    /** Duración autorizada por el código, o null si no coincide con ninguna. Comparación en tiempo constante. */
    fun match(
        mac: (ByteArray) -> ByteArray,
        nonce: String,
        code: String,
        maxDurationMinutes: Int,
    ): Int? {
        val typed = code.filter(Char::isDigit)
        if (typed.length != DIGITS) return null
        var found: Int? = null
        for (duration in ALLOWED_DURATIONS_MINUTES.filter { it <= maxDurationMinutes }) {
            val expected = compute(mac, nonce, duration)
            if (MessageDigest.isEqual(expected.toByteArray(), typed.toByteArray()) && found == null) found = duration
        }
        return found
    }

    fun hmacSha256(
        secret: ByteArray,
        data: ByteArray,
    ): ByteArray = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(secret, "HmacSHA256")) }.doFinal(data)

    private fun truncate(hmac: ByteArray): String {
        val offset = hmac.last().toInt() and 0x0f
        val binary =
            ((hmac[offset].toInt() and 0x7f) shl 24) or
                ((hmac[offset + 1].toInt() and 0xff) shl 16) or
                ((hmac[offset + 2].toInt() and 0xff) shl 8) or
                (hmac[offset + 3].toInt() and 0xff)
        return (binary % MODULO).toString().padStart(DIGITS, '0')
    }
}
