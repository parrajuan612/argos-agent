package co.intact.argos.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SignedDocumentTest {
    private val server = Ed25519.generate()
    private val license = License("dev-1a2b3c4d", "t_demo", 1_000, 2_000)

    private fun sign(type: String) = SignedDocument.issue(server.privateKey, type, License.serializer(), license)

    private fun read(
        document: String,
        key: ByteArray = server.publicKey,
    ) = SignedDocument.verify(listOf(key), SignedDocument.LICENSE, License.serializer(), document)

    @Test
    fun unDocumentoFirmadoSeLee() {
        assertEquals(license, read(sign(SignedDocument.LICENSE)))
    }

    @Test
    fun seRechazaConOtraLlaveOAlterado() {
        val document = sign(SignedDocument.LICENSE)
        assertNull(read(document, Ed25519.generate().publicKey))
        val parts = document.split('.')
        val other =
            Base64Url.encode(
                """{"deviceId":"dev-1a2b3c4d","tenantId":"t_demo","issuedAt":1,"expiresAt":9}""".toByteArray(),
            )
        assertNull(read("${parts[0]}.$other.${parts[2]}"))
        assertNull(read("basura"))
    }

    @Test
    fun unTipoNoSePuedeHacerPasarPorOtro() {
        assertNull(read(sign(SignedDocument.COMMAND)))
        val claims = DeviceJwt.Claims("dev-1a2b3c4d", "t_demo", 0, Long.MAX_VALUE)
        val asPolicy =
            SignedDocument.issue(
                server.privateKey,
                SignedDocument.POLICY,
                DeviceJwt.Claims.serializer(),
                claims,
            )
        assertNull(DeviceJwt.verify(server.publicKey, asPolicy, 1))
    }
}
