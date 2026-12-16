package co.intact.argos.cli

import com.github.ajalt.clikt.testing.test
import kotlin.test.Test
import kotlin.test.assertTrue

class CliTest {
    @Test
    fun ayudaListaElComandoPing() {
        val result = cli().test("--help")
        assertTrue("ping" in result.stdout)
    }

    @Test
    fun versionSeImprime() {
        val result = cli().test("--version")
        assertTrue("0.1.0" in result.stdout)
    }
}
