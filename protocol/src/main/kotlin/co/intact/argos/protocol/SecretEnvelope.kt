package co.intact.argos.protocol

import java.security.KeyFactory
import java.security.PublicKey
import java.security.spec.MGF1ParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource

/**
 * Sobre del secreto HMAC en el enrolamiento: RSA-OAEP con SHA-256 y MGF1-SHA1
 * (Android Keystore no admite otro MGF1 antes de API 34).
 */
object SecretEnvelope {
    const val TRANSFORMATION = "RSA/ECB/OAEPWithSHA-256AndMGF1Padding"

    fun oaepSpec() = OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT)

    fun seal(
        publicKeyBase64: String,
        secret: ByteArray,
    ): String {
        val spec = X509EncodedKeySpec(Base64.getDecoder().decode(publicKeyBase64))
        val key: PublicKey = KeyFactory.getInstance("RSA").generatePublic(spec)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, oaepSpec())
        return Base64.getEncoder().encodeToString(cipher.doFinal(secret))
    }
}
