package co.intact.argos.protocol

import org.bouncycastle.crypto.generators.Ed25519KeyPairGenerator
import org.bouncycastle.crypto.params.Ed25519KeyGenerationParameters
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.bouncycastle.crypto.params.Ed25519PublicKeyParameters
import org.bouncycastle.crypto.signers.Ed25519Signer
import java.security.SecureRandom

/**
 * Ed25519 del servidor (SDD §8.3, §11): firma política, licencia, desbloqueo y manifiestos.
 * Llaves en bytes crudos (32 B); en texto, base64url.
 */
object Ed25519 {
    const val KEY_SIZE = 32
    const val SIGNATURE_SIZE = 64

    class KeyPair(
        val privateKey: ByteArray,
        val publicKey: ByteArray,
    )

    fun generate(random: SecureRandom = SecureRandom()): KeyPair {
        val generator = Ed25519KeyPairGenerator()
        generator.init(Ed25519KeyGenerationParameters(random))
        val pair = generator.generateKeyPair()
        return KeyPair(
            (pair.private as Ed25519PrivateKeyParameters).encoded,
            (pair.public as Ed25519PublicKeyParameters).encoded,
        )
    }

    fun publicKeyOf(privateKey: ByteArray): ByteArray =
        Ed25519PrivateKeyParameters(privateKey, 0).generatePublicKey().encoded

    fun sign(
        privateKey: ByteArray,
        message: ByteArray,
    ): ByteArray {
        val signer = Ed25519Signer()
        signer.init(true, Ed25519PrivateKeyParameters(privateKey, 0))
        signer.update(message, 0, message.size)
        return signer.generateSignature()
    }

    fun verify(
        publicKey: ByteArray,
        message: ByteArray,
        signature: ByteArray,
    ): Boolean {
        if (publicKey.size != KEY_SIZE || signature.size != SIGNATURE_SIZE) return false
        val verifier = Ed25519Signer()
        verifier.init(false, Ed25519PublicKeyParameters(publicKey, 0))
        verifier.update(message, 0, message.size)
        return verifier.verifySignature(signature)
    }

    fun encodeKey(key: ByteArray): String = Base64Url.encode(key)

    fun decodeKey(text: String): ByteArray? = Base64Url.decode(text.trim())?.takeIf { it.size == KEY_SIZE }
}
