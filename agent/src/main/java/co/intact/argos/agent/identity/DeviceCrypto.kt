package co.intact.argos.agent.identity

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.KeyProtection
import co.intact.argos.protocol.SecretEnvelope
import java.security.GeneralSecurityException
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.ProviderException
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

/** Operaciones con las llaves del equipo (§8); separadas para probar el enrolamiento en JVM. */
interface DeviceCrypto {
    /** Crea las llaves si no existen; [challenge] queda dentro del certificado de atestación. */
    fun ensureKeys(challenge: ByteArray)

    fun publicKey(): String

    fun encryptionKey(): String

    /** Cadena de certificados (DER base64); vacía si no hay atestación. */
    fun attestation(): List<String>

    fun sign(data: ByteArray): String

    /** Descifra el secreto HMAC y lo deja como llave no exportable. */
    fun importUnlockSecret(encrypted: String)

    /** HMAC-SHA256 con el secreto de desbloqueo, o null si no se ha importado. */
    fun unlockMac(): ((ByteArray) -> ByteArray)?

    /** Descifra un sobre ([co.intact.argos.protocol.SecretEnvelope]) hecho con la llave pública de este equipo. */
    fun decrypt(encrypted: String): ByteArray
}

/** Llaves en Android Keystore: no se pueden exportar; StrongBox y atestación si el hardware los tiene. */
class AndroidDeviceCrypto : DeviceCrypto {
    private val keyStore: KeyStore by lazy { KeyStore.getInstance(PROVIDER).apply { load(null) } }

    override fun ensureKeys(challenge: ByteArray) {
        if (!keyStore.containsAlias(SIGNING)) generateSigningKey(challenge)
        if (!keyStore.containsAlias(ENCRYPTION)) {
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, PROVIDER).run {
                initialize(
                    KeyGenParameterSpec
                        .Builder(ENCRYPTION, KeyProperties.PURPOSE_DECRYPT)
                        .setKeySize(RSA_BITS)
                        .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA1)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
                        .build(),
                )
                generateKeyPair()
            }
        }
    }

    private fun generateSigningKey(challenge: ByteArray) {
        // De lo más fuerte a lo más compatible: no todo hardware tiene StrongBox ni atestación.
        val options = listOf(true to true, false to true, false to false)
        for ((strongBox, attest) in options) {
            try {
                val spec =
                    KeyGenParameterSpec
                        .Builder(SIGNING, KeyProperties.PURPOSE_SIGN)
                        .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                        .setDigests(KeyProperties.DIGEST_SHA256)
                        .setIsStrongBoxBacked(strongBox)
                if (attest) spec.setAttestationChallenge(challenge)
                KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, PROVIDER).run {
                    initialize(spec.build())
                    generateKeyPair()
                }
                return
            } catch (e: ProviderException) {
                if (!strongBox && !attest) throw e
            }
        }
    }

    override fun publicKey(): String = encoded(SIGNING)

    override fun encryptionKey(): String = encoded(ENCRYPTION)

    override fun attestation(): List<String> =
        keyStore
            .getCertificateChain(SIGNING)
            .orEmpty()
            .takeIf { it.size > 1 }
            .orEmpty()
            .map { Base64.getEncoder().encodeToString(it.encoded) }

    override fun sign(data: ByteArray): String =
        Signature.getInstance("SHA256withECDSA").run {
            initSign(keyStore.getKey(SIGNING, null) as PrivateKey)
            update(data)
            Base64.getEncoder().encodeToString(sign())
        }

    override fun decrypt(encrypted: String): ByteArray {
        val cipher = Cipher.getInstance(SecretEnvelope.TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, keyStore.getKey(ENCRYPTION, null), SecretEnvelope.oaepSpec())
        return cipher.doFinal(Base64.getDecoder().decode(encrypted))
    }

    override fun importUnlockSecret(encrypted: String) {
        val secret = decrypt(encrypted)
        try {
            keyStore.setEntry(
                UNLOCK,
                KeyStore.SecretKeyEntry(SecretKeySpec(secret, KeyProperties.KEY_ALGORITHM_HMAC_SHA256)),
                KeyProtection.Builder(KeyProperties.PURPOSE_SIGN).build(),
            )
        } finally {
            secret.fill(0)
        }
    }

    override fun unlockMac(): ((ByteArray) -> ByteArray)? {
        val key =
            try {
                keyStore.getKey(UNLOCK, null) as SecretKey?
            } catch (_: GeneralSecurityException) {
                null
            } ?: return null
        return { data ->
            Mac.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256).run {
                init(key)
                doFinal(data)
            }
        }
    }

    private fun encoded(alias: String): String =
        Base64.getEncoder().encodeToString(keyStore.getCertificate(alias).publicKey.encoded)

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
        const val SIGNING = "argos-device-ec"
        const val ENCRYPTION = "argos-device-rsa"
        const val UNLOCK = "argos-unlock-hmac"
        const val RSA_BITS = 2048
    }
}
