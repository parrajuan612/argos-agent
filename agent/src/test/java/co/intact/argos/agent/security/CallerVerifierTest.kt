package co.intact.argos.agent.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CallerVerifierTest {
    private val trustedHash = "AA".repeat(32)
    private val otherHash = "BB".repeat(32)

    private class FakeSource(
        val uids: Map<Int, List<String>>,
        val signers: Map<String, List<String>>,
    ) : PackageSignatureSource {
        override fun packagesForUid(uid: Int) = uids[uid].orEmpty()

        override fun signerSha256(packageName: String) = signers[packageName].orEmpty()
    }

    private fun verifier(
        source: PackageSignatureSource,
        spec: String = "co.intact.argos=$trustedHash",
    ) = CallerVerifier(source, StaticTrustedCallers(spec))

    @Test
    fun paqueteYCertificadoAutorizadosPasan() {
        val source = FakeSource(mapOf(10100 to listOf("co.intact.argos")), mapOf("co.intact.argos" to listOf(trustedHash)))
        assertEquals(CallerCheck.Allowed("co.intact.argos"), verifier(source).verify(10100))
    }

    @Test
    fun paqueteAutorizadoConOtroCertificadoSeRechaza() {
        val source = FakeSource(mapOf(10100 to listOf("co.intact.argos")), mapOf("co.intact.argos" to listOf(otherHash)))
        val check = verifier(source).verify(10100)
        assertTrue(check is CallerCheck.Rejected)
        assertEquals(mapOf("co.intact.argos" to listOf(otherHash)), (check as CallerCheck.Rejected).signers)
    }

    @Test
    fun paqueteNoListadoSeRechazaAunqueTengaElCertificado() {
        val source = FakeSource(mapOf(10200 to listOf("com.malicioso")), mapOf("com.malicioso" to listOf(trustedHash)))
        assertTrue(verifier(source).verify(10200) is CallerCheck.Rejected)
    }

    @Test
    fun uidDesconocidoSeRechaza() {
        assertTrue(verifier(FakeSource(emptyMap(), emptyMap())).verify(99999) is CallerCheck.Rejected)
    }

    @Test
    fun sinCertificadosLegiblesSeRechaza() {
        val source = FakeSource(mapOf(10100 to listOf("co.intact.argos")), emptyMap())
        assertTrue(verifier(source).verify(10100) is CallerCheck.Rejected)
    }

    @Test
    fun conVariosFirmantesTodosDebenEstarAutorizados() {
        val source =
            FakeSource(
                mapOf(10100 to listOf("co.intact.argos")),
                mapOf("co.intact.argos" to listOf(trustedHash, otherHash)),
            )
        assertTrue(verifier(source).verify(10100) is CallerCheck.Rejected)
        assertEquals(
            CallerCheck.Allowed("co.intact.argos"),
            verifier(source, "co.intact.argos=$trustedHash|$otherHash").verify(10100),
        )
    }

    @Test
    fun uidCompartidoPasaSiAlgunPaqueteEsConfiable() {
        val source =
            FakeSource(
                mapOf(10300 to listOf("com.otro", "co.intact.argos")),
                mapOf("com.otro" to listOf(otherHash), "co.intact.argos" to listOf(trustedHash)),
            )
        assertEquals(CallerCheck.Allowed("co.intact.argos"), verifier(source).verify(10300))
    }

    @Test
    fun hashEnMinusculasDelSistemaSeNormaliza() {
        val source =
            FakeSource(mapOf(10100 to listOf("co.intact.argos")), mapOf("co.intact.argos" to listOf(trustedHash.lowercase())))
        assertEquals(CallerCheck.Allowed("co.intact.argos"), verifier(source).verify(10100))
    }

    @Test
    fun sinTrustedCallersNadiePasa() {
        val source = FakeSource(mapOf(10100 to listOf("co.intact.argos")), mapOf("co.intact.argos" to listOf(trustedHash)))
        assertTrue(verifier(source, spec = "").verify(10100) is CallerCheck.Rejected)
    }
}
