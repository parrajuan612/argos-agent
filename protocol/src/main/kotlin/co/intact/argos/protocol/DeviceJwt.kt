package co.intact.argos.protocol

import kotlinx.serialization.Serializable

/** Token de dispositivo (SDD §8.4): JWT firmado con la Ed25519 del servidor (`alg=EdDSA`), 15 min. */
object DeviceJwt {
    const val LIFETIME_SECONDS = 15 * 60L
    private const val TYPE = "JWT"

    @Serializable
    data class Claims(
        val sub: String,
        val tenant: String,
        val iat: Long,
        val exp: Long,
    )

    fun issue(
        privateKey: ByteArray,
        claims: Claims,
    ): String = SignedDocument.issue(privateKey, TYPE, Claims.serializer(), claims)

    /** Claims si la firma es válida, es un token de dispositivo y no venció; null en cualquier otro caso. */
    fun verify(
        publicKey: ByteArray,
        token: String,
        nowSeconds: Long,
    ): Claims? =
        SignedDocument.verify(listOf(publicKey), TYPE, Claims.serializer(), token)?.takeIf { nowSeconds < it.exp }
}
