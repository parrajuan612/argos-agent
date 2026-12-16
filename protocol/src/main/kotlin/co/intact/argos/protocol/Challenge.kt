package co.intact.argos.protocol

import java.security.SecureRandom

/**
 * Código de reto que muestra el agente (SDD §6.2): `deviceId corto + nonce de 6 caracteres`.
 * Alfabeto sin caracteres ambiguos (0/O, 1/I/L) para dictarlo por teléfono.
 */
object Challenge {
    const val NONCE_LENGTH = 6
    const val SHORT_ID_LENGTH = 4
    private const val ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ"

    fun newNonce(random: SecureRandom = SecureRandom()): String =
        buildString(NONCE_LENGTH) { repeat(NONCE_LENGTH) { append(ALPHABET[random.nextInt(ALPHABET.length)]) } }

    fun isValidNonce(nonce: String): Boolean = nonce.length == NONCE_LENGTH && nonce.all { it in ALPHABET }

    /** Últimos 4 caracteres del deviceId en mayúsculas (p. ej. `dev-1a2b3c4d` → `3C4D`). */
    fun shortDeviceId(deviceId: String): String = deviceId.takeLast(SHORT_ID_LENGTH).uppercase()

    /** Lo que ve el técnico y dicta a Intact: `3C4D-K7Q2MX`. */
    fun display(
        deviceId: String,
        nonce: String,
    ): String = "${shortDeviceId(deviceId)}-$nonce"
}
