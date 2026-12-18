package co.intact.argos.protocol

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

/**
 * Documento firmado por el servidor con su Ed25519, en forma compacta de JWS (`cabecera.cuerpo.firma`).
 * La misma llave firma tokens, política, licencia y comandos: el tipo (`typ`) va dentro de lo firmado
 * y se exige al verificar, para que un documento no se pueda presentar como otro.
 */
object SignedDocument {
    const val POLICY = "argos-policy"
    const val LICENSE = "argos-license"
    const val COMMAND = "argos-command"
    const val WIFI = "argos-wifi"
    const val RELEASE = "argos-release"

    @Serializable
    private data class Header(
        val alg: String = "EdDSA",
        val typ: String,
    )

    fun <T> issue(
        privateKey: ByteArray,
        type: String,
        serializer: KSerializer<T>,
        value: T,
    ): String {
        val header = encode(ApiJson.encodeToString(Header.serializer(), Header(typ = type)))
        val body = encode(ApiJson.encodeToString(serializer, value))
        val signature = Ed25519.sign(privateKey, "$header.$body".toByteArray(Charsets.US_ASCII))
        return "$header.$body.${Base64Url.encode(signature)}"
    }

    /** El contenido si la firma es de alguna llave de confianza y el tipo es [type]; si no, null. */
    fun <T> verify(
        trustedKeys: List<ByteArray>,
        type: String,
        serializer: KSerializer<T>,
        document: String,
    ): T? {
        val parts = document.split('.')
        if (parts.size != 3) return null
        val signature = Base64Url.decode(parts[2]) ?: return null
        val signed = "${parts[0]}.${parts[1]}".toByteArray(Charsets.US_ASCII)
        if (trustedKeys.none { Ed25519.verify(it, signed, signature) }) return null
        val header = decode(Header.serializer(), parts[0]) ?: return null
        if (header.alg != "EdDSA" || header.typ != type) return null
        return decode(serializer, parts[1])
    }

    private fun <T> decode(
        serializer: KSerializer<T>,
        part: String,
    ): T? {
        val bytes = Base64Url.decode(part) ?: return null
        return try {
            ApiJson.decodeFromString(serializer, bytes.toString(Charsets.UTF_8))
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun encode(json: String) = Base64Url.encode(json.toByteArray(Charsets.UTF_8))
}
