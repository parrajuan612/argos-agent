package co.intact.argos.protocol

import java.io.File
import java.security.SecureRandom
import java.util.Base64

/**
 * Llaves de desarrollo de F2 (CLI y mock-server), siempre fuera del repositorio. En producción la llave
 * Ed25519 vive en el servidor (§11) y el secreto HMAC sale del enrolamiento (F3).
 */
class DevKeys(
    val privateKey: ByteArray,
    val publicKey: ByteArray,
    val deviceSecret: ByteArray,
) {
    class Grant(
        val token: String,
        val code: String?,
    )

    /**
     * Token QR y, si la duración lo admite, código numérico para un reto `XXXX-NNNNNN`.
     * Null si el reto no es de ese equipo o la duración no es válida.
     */
    fun grant(
        deviceId: String,
        challenge: String,
        durationMinutes: Int,
        nowSeconds: Long,
    ): Grant? {
        val text = challenge.trim().uppercase()
        val shortId = text.substringBefore('-')
        val nonce = text.substringAfter('-', "")
        val valid =
            shortId == Challenge.shortDeviceId(deviceId) &&
                Challenge.isValidNonce(nonce) &&
                durationMinutes in 1..MAX_MINUTES
        if (!valid) return null
        val code =
            durationMinutes
                .takeIf { it in HmacCode.ALLOWED_DURATIONS_MINUTES }
                ?.let { HmacCode.compute(deviceSecret, nonce, it) }
        return Grant(UnlockToken.issue(privateKey, deviceId, nonce, durationMinutes, nowSeconds), code)
    }

    fun save(dir: File) {
        dir.mkdirs()
        dir.ownerOnly(executable = true)
        write(dir, PRIVATE, privateKey)
        write(dir, PUBLIC, publicKey)
        write(dir, SECRET, deviceSecret)
    }

    companion object {
        private const val PRIVATE = "ed25519.key"
        private const val PUBLIC = "ed25519.pub"
        private const val SECRET = "device-secret"
        private const val MAX_MINUTES = 30

        fun defaultDir(): File = File(System.getenv("ARGOS_DEV_DIR") ?: "${System.getProperty("user.home")}/.argos-dev")

        fun generate(random: SecureRandom = SecureRandom()): DevKeys {
            val pair = Ed25519.generate(random)
            return DevKeys(pair.privateKey, pair.publicKey, ByteArray(Ed25519.KEY_SIZE).also(random::nextBytes))
        }

        /** Null si falta algún archivo o está dañado. */
        fun load(dir: File = defaultDir()): DevKeys? {
            fun read(name: String): ByteArray? =
                File(dir, name).takeIf { it.isFile }?.let { Ed25519.decodeKey(it.readText()) }
            val private = read(PRIVATE) ?: return null
            val public = read(PUBLIC) ?: return null
            val secret = read(SECRET) ?: return null
            return DevKeys(private, public, secret)
        }

        private fun write(
            dir: File,
            name: String,
            bytes: ByteArray,
        ) {
            val file = File(dir, name)
            file.createNewFile()
            file.ownerOnly(executable = false)
            file.writeText(Base64.getUrlEncoder().withoutPadding().encodeToString(bytes))
        }

        private fun File.ownerOnly(executable: Boolean) {
            setReadable(false, false)
            setWritable(false, false)
            setExecutable(false, false)
            setReadable(true, true)
            setWritable(true, true)
            if (executable) setExecutable(true, true)
        }
    }
}
