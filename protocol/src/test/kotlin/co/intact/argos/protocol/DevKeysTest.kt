package co.intact.argos.protocol

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class DevKeysTest {
    private val keys = DevKeys.generate()

    @Test
    fun seGuardanYSeVuelvenALeer() {
        val dir = Files.createTempDirectory("argos-dev").toFile()
        keys.save(dir)
        val loaded = DevKeys.load(dir)!!
        assertContentEquals(keys.privateKey, loaded.privateKey)
        assertContentEquals(keys.deviceSecret, loaded.deviceSecret)
        dir.deleteRecursively()
    }

    @Test
    fun elTokenEmitidoLoAceptaElVerificador() {
        val grant = keys.grant("dev-1a2b3c4d", "3c4d-k7q2mx", 30, 1_000)!!
        val result =
            UnlockToken.verify(grant.token, listOf(keys.publicKey), "dev-1a2b3c4d", "K7Q2MX", 30, 1_000)
        assertIs<UnlockVerification.Accepted>(result)
    }

    @Test
    fun rechazaRetoAjenoODuracionExcesiva() {
        assertNull(keys.grant("dev-1a2b3c4d", "FFFF-K7Q2MX", 30, 1_000))
        assertNull(keys.grant("dev-1a2b3c4d", "3C4D-K7Q2MX", 31, 1_000))
        assertNull(keys.grant("dev-1a2b3c4d", "3C4D", 30, 1_000)?.code)
    }
}
