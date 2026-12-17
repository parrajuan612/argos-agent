package co.intact.argos.agent.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StaticTrustedCallersTest {
    @Test
    fun parseaVariosPaquetesYHashes() {
        val parsed = StaticTrustedCallers.parse("a.b=AA|bb ; c.d=CC")
        assertEquals(mapOf("a.b" to setOf("AA", "BB"), "c.d" to setOf("CC")), parsed)
    }

    @Test
    fun aceptaFormatoKeytoolConDosPuntos() {
        val callers = StaticTrustedCallers("co.intact.argos=fa:c6:17")
        assertEquals(setOf("FAC617"), callers.trustedCertsFor("co.intact.argos"))
    }

    @Test
    fun especificacionVaciaNoAutorizaANadie() {
        assertTrue(StaticTrustedCallers("").trustedCertsFor("co.intact.argos").isEmpty())
    }

    @Test(expected = IllegalArgumentException::class)
    fun entradaSinIgualEsInvalida() {
        StaticTrustedCallers.parse("co.intact.argos")
    }

    @Test
    fun laPoliticaReemplazaALaListaCompiladaCuandoTraeLaSuya() {
        val fallback = StaticTrustedCallers("co.intact.argos.testclient=AA")
        var fromPolicy = emptyMap<String, List<String>>()
        val callers = PolicyTrustedCallers({ fromPolicy }, fallback)
        assertEquals(setOf("AA"), callers.trustedCertsFor("co.intact.argos.testclient"))
        fromPolicy = mapOf("com.vault.argos" to listOf("fa:c6:17"))
        assertEquals(setOf("FAC617"), callers.trustedCertsFor("com.vault.argos"))
        assertTrue(callers.trustedCertsFor("co.intact.argos.testclient").isEmpty())
    }
}
