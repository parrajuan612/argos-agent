package co.intact.argos.protocol

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals

class DevKeysTest {
    @Test
    fun seGuardanYSeVuelvenALeer() {
        val keys = DevKeys.generate()
        val dir = Files.createTempDirectory("argos-dev").toFile()
        keys.save(dir)
        val loaded = DevKeys.load(dir)!!
        assertContentEquals(keys.privateKey, loaded.privateKey)
        assertContentEquals(keys.publicKey, loaded.publicKey)
        dir.deleteRecursively()
    }
}
