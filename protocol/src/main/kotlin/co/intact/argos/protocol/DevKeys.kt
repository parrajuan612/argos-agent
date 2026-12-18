package co.intact.argos.protocol

import java.io.File
import java.util.Base64

/**
 * Llave Ed25519 de desarrollo del mock-server, siempre fuera del repositorio. En producción vive en el
 * servidor real (§11). El agente la recibe en el enrolamiento; los secretos HMAC son por equipo.
 */
class DevKeys(
    val privateKey: ByteArray,
    val publicKey: ByteArray,
) {
    fun save(dir: File) {
        dir.mkdirs()
        dir.ownerOnly(executable = true)
        write(dir, PRIVATE, privateKey)
        write(dir, PUBLIC, publicKey)
    }

    companion object {
        private const val PRIVATE = "ed25519.key"
        private const val PUBLIC = "ed25519.pub"

        fun defaultDir(): File = File(System.getenv("ARGOS_DEV_DIR") ?: "${System.getProperty("user.home")}/.argos-dev")

        fun generate(): DevKeys = Ed25519.generate().let { DevKeys(it.privateKey, it.publicKey) }

        /** Null si falta algún archivo o está dañado. */
        fun load(dir: File = defaultDir()): DevKeys? {
            fun read(name: String): ByteArray? =
                File(dir, name).takeIf { it.isFile }?.let { Ed25519.decodeKey(it.readText()) }
            val private = read(PRIVATE) ?: return null
            val public = read(PUBLIC) ?: return null
            return DevKeys(private, public)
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
