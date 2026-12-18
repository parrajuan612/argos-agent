package co.intact.argos.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

/** Token de dispositivo (SDD §8.4): JWT firmado con la Ed25519 del servidor (`alg=EdDSA`), 15 min. */
object DeviceJwt {
    const val LIFETIME_SECONDS = 15 * 60L

    @Serializable
    private data class Header(
        val alg: String = "EdDSA",
        val typ: String = "JWT",
    )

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
    ): String {
        val header = encode(ApiJson.encodeToString(Header.serializer(), Header()))
        val body = encode(ApiJson.encodeToString(Claims.serializer(), claims))
        val signature = Ed25519.sign(privateKey, "$header.$body".toByteArray(Charsets.US_ASCII))
        return "$header.$body.${Base64Url.encode(signature)}"
    }

    /** Claims si la firma es válida y no venció; null en cualquier otro caso. */
    fun verify(
        publicKey: ByteArray,
        token: String,
        nowSeconds: Long,
    ): Claims? {
        val parts = token.split('.')
        if (parts.size != 3) return null
        val signature = Base64Url.decode(parts[2]) ?: return null
        if (!Ed25519.verify(publicKey, "${parts[0]}.${parts[1]}".toByteArray(Charsets.US_ASCII), signature)) return null
        val body = Base64Url.decode(parts[1]) ?: return null
        val claims =
            try {
                ApiJson.decodeFromString(Claims.serializer(), body.toString(Charsets.UTF_8))
            } catch (_: SerializationException) {
                return null
            }
        return claims.takeIf { nowSeconds < it.exp }
    }

    private fun encode(json: String) = Base64Url.encode(json.toByteArray(Charsets.UTF_8))
}
