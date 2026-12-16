package co.intact.argos.agent.state

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StateMachineTest {
    private var now = 1_000_000L
    private val machine = StateMachine(clock = { now }, maxMaintenanceMinutes = { 30 })
    private val kiosk = AgentStatus(AgentMode.KIOSK)
    private val locked = AgentStatus(AgentMode.LOCKED, lockReason = LockReason.ADMIN)

    private fun maintenance(minutes: Int) = AgentEvent.StartMaintenance(now + minutes * 60_000L, MaintenanceVia.SIGNED_QR)

    @Test
    fun aprovisionamientoLlegaAKiosco() {
        val provisioning = machine.reduce(AgentStatus(), AgentEvent.DeviceOwnerGranted).next
        assertEquals(AgentMode.PROVISIONING, provisioning.mode)
        assertEquals(AgentMode.KIOSK, machine.reduce(provisioning, AgentEvent.ProvisioningCompleted).next.mode)
    }

    @Test
    fun mantenimientoDesdeKioscoGuardaVencimientoYVia() {
        val next = machine.reduce(kiosk, maintenance(30)).next
        assertEquals(AgentMode.MAINTENANCE, next.mode)
        assertEquals(now + 30 * 60_000L, next.maintenanceUntil)
        assertEquals(MaintenanceVia.SIGNED_QR, next.maintenanceVia)
    }

    @Test
    fun bloqueadoTienePrioridadSobreMantenimiento() {
        val t = machine.reduce(locked, maintenance(10))
        assertFalse(t.accepted)
        assertEquals(locked, t.next)
    }

    @Test
    fun mantenimientoNoPuedeExcederElMaximo() {
        assertFalse(machine.reduce(kiosk, maintenance(31)).accepted)
        assertFalse(machine.reduce(kiosk, maintenance(0)).accepted)
    }

    @Test
    fun mantenimientoVenceSoloConElTiempo() {
        val inMaintenance = machine.reduce(kiosk, maintenance(15)).next
        now += 14 * 60_000L
        assertEquals(AgentMode.MAINTENANCE, machine.reduce(inMaintenance, AgentEvent.Tick).next.mode)
        now += 60_000L
        assertEquals(AgentMode.KIOSK, machine.reduce(inMaintenance, AgentEvent.Tick).next.mode)
    }

    @Test
    fun reinicioTerminaMantenimientoPeroNoElBloqueo() {
        val inMaintenance = machine.reduce(kiosk, maintenance(15)).next
        assertEquals(AgentMode.KIOSK, machine.reduce(inMaintenance, AgentEvent.Boot).next.mode)
        assertEquals(locked, machine.reduce(locked, AgentEvent.Boot).next)
    }

    @Test
    fun terminarMantenimientoVuelveAKiosco() {
        val inMaintenance = machine.reduce(kiosk, maintenance(15)).next
        val t = machine.reduce(inMaintenance, AgentEvent.EndMaintenance(EndCause.USER))
        assertEquals(AgentStatus(AgentMode.KIOSK), t.next)
    }

    @Test
    fun bloqueoDesdeKioscoOMantenimientoYDesbloqueoAKiosco() {
        val fromMaintenance = machine.reduce(machine.reduce(kiosk, maintenance(15)).next, AgentEvent.Lock(LockReason.LEASE_EXPIRED))
        assertEquals(AgentMode.LOCKED, fromMaintenance.next.mode)
        assertEquals(LockReason.LEASE_EXPIRED, fromMaintenance.next.lockReason)
        assertEquals(AgentMode.KIOSK, machine.reduce(fromMaintenance.next, AgentEvent.Unlock).next.mode)
    }

    @Test
    fun noSeBloqueaNiDesbloqueaFueraDeLugar() {
        assertFalse(machine.reduce(AgentStatus(), AgentEvent.Lock(LockReason.ADMIN)).accepted)
        assertFalse(machine.reduce(kiosk, AgentEvent.Unlock).accepted)
        assertFalse(machine.reduce(kiosk, AgentEvent.EndMaintenance(EndCause.USER)).accepted)
    }

    @Test
    fun eventosNeutrosNoCambianNada() {
        val t = machine.reduce(kiosk, AgentEvent.Tick)
        assertTrue(t.accepted)
        assertFalse(t.modeChanged)
        assertEquals(kiosk, t.next)
    }
}
