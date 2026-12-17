package co.intact.argos.agent.license

import co.intact.argos.agent.state.AgentEvent
import co.intact.argos.agent.state.AgentMode
import co.intact.argos.agent.state.AgentStatus
import co.intact.argos.agent.state.LockReason
import co.intact.argos.agent.state.StateMachine
import co.intact.argos.protocol.Ed25519
import co.intact.argos.protocol.License
import co.intact.argos.protocol.SignedDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LeaseTest {
    private val server = Ed25519.generate()
    private val hour = 3_600_000L
    private var clock = 1_000 * hour
    private var enforced = true
    private var status = AgentStatus(AgentMode.KIOSK)
    private val warnings = mutableListOf<Long>()
    private val scheduled = mutableListOf<Long>()
    private val audit = mutableListOf<String>()
    private val store =
        object : LicenseStore {
            override var signed: String? = null
            override var highWater = 0L
        }
    private val licenses = LicenseManager(store, { listOf(server.publicKey) }, { "dev-1" }, { "t1" }, { clock })
    private val machine = StateMachine({ clock }, { 30 })
    private val guard =
        LeaseGuard(
            licenses = licenses,
            enforced = { enforced },
            status = { status },
            dispatch = { e: AgentEvent ->
                machine.reduce(status, e).also { status = it.next }
            },
            onWarning = { warnings += it },
            scheduleCheck = { scheduled += it },
            audit = { type, detail, _ -> audit += "$type $detail" },
        )

    private fun license(
        expiresIn: Long,
        device: String = "dev-1",
        tenant: String = "t1",
        key: ByteArray = server.privateKey,
        type: String = SignedDocument.LICENSE,
    ) = SignedDocument.issue(key, type, License.serializer(), License(device, tenant, clock, clock + expiresIn))

    @Test
    fun aceptaLaFirmadaYRechazaLasDemas() {
        assertTrue(licenses.accept(license(10 * hour)) is LicenseManager.Outcome.Accepted)
        val bad = listOf(license(99 * hour, device = "dev-2"), license(99 * hour, tenant = "t2"), license(99 * hour, key = Ed25519.generate().privateKey), license(99 * hour, type = SignedDocument.POLICY))
        bad.forEach { assertTrue(licenses.accept(it) is LicenseManager.Outcome.Rejected) }
        assertEquals(clock + 10 * hour, licenses.expiresAt)
    }

    @Test
    fun noAceptaUnaVencidaNiUnaQueNoRenueva() {
        assertEquals("vencida", (licenses.accept(license(-hour)) as LicenseManager.Outcome.Rejected).reason)
        licenses.accept(license(10 * hour))
        assertEquals("no_renueva", (licenses.accept(license(5 * hour)) as LicenseManager.Outcome.Rejected).reason)
        assertTrue(licenses.accept(license(20 * hour)) is LicenseManager.Outcome.Accepted)
    }

    @Test
    fun vencidaBloqueaYRenovadaDesbloquea() {
        licenses.accept(license(100 * hour))
        guard.check()
        assertEquals(AgentMode.KIOSK, status.mode)
        clock += 101 * hour
        guard.check()
        assertEquals(AgentMode.LOCKED, status.mode)
        assertEquals(LockReason.LEASE_EXPIRED, status.lockReason)
        licenses.accept(license(100 * hour))
        guard.check()
        assertEquals(AgentMode.KIOSK, status.mode)
    }

    @Test
    fun sinClausulaNoBloquea() {
        enforced = false
        licenses.accept(license(hour))
        clock += 2 * hour
        guard.check()
        assertEquals(AgentMode.KIOSK, status.mode)
    }

    @Test
    fun sinLicenciaNoBloquea() {
        guard.check()
        assertEquals(AgentMode.KIOSK, status.mode)
        assertNull(licenses.millisToNextChange())
    }

    @Test
    fun atrasarElRelojNoAlargaLaLicencia() {
        licenses.accept(license(10 * hour))
        clock += 9 * hour
        guard.check()
        clock -= 8 * hour // alguien atrasa el reloj: la hora vigente no baja de lo ya visto
        assertEquals(hour, licenses.millisToNextChange())
        clock += 8 * hour + hour // el reloj vuelve a su sitio y pasa la hora que faltaba
        guard.check()
        assertEquals(AgentMode.LOCKED, status.mode)
    }

    @Test
    fun avisaUnaVezAlEntrarALas48Horas() {
        licenses.accept(license(100 * hour))
        guard.check()
        assertTrue(warnings.isEmpty())
        assertEquals(52 * hour, scheduled.last())
        clock += 53 * hour
        guard.check()
        guard.check()
        assertEquals(listOf(licenses.expiresAt), warnings)
        assertEquals(47 * hour, scheduled.last())
    }
}
