package co.intact.argos.agent.policy

import co.intact.argos.protocol.Ed25519
import co.intact.argos.protocol.Policy
import co.intact.argos.protocol.SignedDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PolicyManagerTest {
    private val server = Ed25519.generate()
    private var tenant: String? = "t_demo"
    private val store =
        object : PolicyStore {
            override var signed: String? = null
        }
    private val local = Policy(version = 0, kiosk = Policy.Kiosk("com.vault.argos.demo", listOf("com.vault.argos.demo")))
    private val manager =
        PolicyManager(store, { local }, { listOf(server.publicKey) }, { tenant })

    private fun signed(
        version: Long,
        tenantId: String = "t_demo",
        key: ByteArray = server.privateKey,
        type: String = SignedDocument.POLICY,
        phone: String = "+57 300 0000000",
    ): String {
        val policy =
            Policy(
                version = version,
                tenantId = tenantId,
                kiosk = Policy.Kiosk("com.vault.argos", listOf("com.vault.argos")),
                branding = Policy.Branding(supportPhone = phone),
            )
        return SignedDocument.issue(key, type, Policy.serializer(), policy)
    }

    private fun rejected(outcome: PolicyManager.Outcome) = (outcome as PolicyManager.Outcome.Rejected).reason

    @Test
    fun sinPoliticaDelServidorRigeLaLocal() {
        assertEquals(local, manager.current())
        assertEquals(0, manager.version)
    }

    @Test
    fun aceptaUnaPoliticaFirmadaYLaConserva() {
        assertEquals(PolicyManager.Outcome.Accepted(3), manager.accept(signed(3)))
        assertEquals("com.vault.argos", manager.current().kiosk.homePackage)
        assertEquals(3, manager.version)
        // Otro proceso (otra instancia) la encuentra guardada.
        val after = PolicyManager(store, { local }, { listOf(server.publicKey) }, { tenant })
        assertEquals(3, after.version)
    }

    @Test
    fun descartaLoQueNoPasaLasVerificacionesYConservaLaAnterior() {
        manager.accept(signed(3, phone = "+57 311 1111111"))
        val impostor = Ed25519.generate()
        assertEquals(PolicyManager.BAD_SIGNATURE, rejected(manager.accept(signed(9, key = impostor.privateKey))))
        assertEquals(PolicyManager.BAD_SIGNATURE, rejected(manager.accept(signed(9, type = SignedDocument.LICENSE))))
        assertEquals(PolicyManager.OTHER_TENANT, rejected(manager.accept(signed(9, tenantId = "t_otro"))))
        assertEquals(PolicyManager.OLD_VERSION, rejected(manager.accept(signed(3))))
        assertEquals(PolicyManager.OLD_VERSION, rejected(manager.accept(signed(2))))
        assertEquals(PolicyManager.BAD_SIGNATURE, rejected(manager.accept("basura")))
        assertEquals(3, manager.version)
        assertEquals("+57 311 1111111", manager.current().branding.supportPhone)
    }

    @Test
    fun sinEnrolarNoAcepta() {
        tenant = null
        assertEquals(PolicyManager.NOT_ENROLLED, rejected(manager.accept(signed(1))))
    }

    @Test
    fun loGuardadoNoValeSiCambiaElClienteOLasLlaves() {
        manager.accept(signed(3))
        tenant = "t_otro"
        assertEquals(local, PolicyManager(store, { local }, { listOf(server.publicKey) }, { tenant }).current())
        tenant = "t_demo"
        val otherKeys = PolicyManager(store, { local }, { listOf(Ed25519.generate().publicKey) }, { tenant })
        assertEquals(local, otherKeys.current())
        assertTrue(store.signed != null)
    }
}

