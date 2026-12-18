package co.intact.argos.agent

import co.intact.argos.agent.audit.AuditDao
import co.intact.argos.agent.audit.AuditEvent
import co.intact.argos.agent.audit.AuditLog
import co.intact.argos.agent.policy.DeviceConfig
import co.intact.argos.agent.policy.PolicyEngine
import co.intact.argos.agent.state.AgentEvent
import co.intact.argos.agent.state.AgentMode
import co.intact.argos.agent.state.AgentStateController
import co.intact.argos.agent.state.AgentStatus
import co.intact.argos.agent.state.MaintenanceVia
import co.intact.argos.agent.state.StateMachine
import co.intact.argos.agent.state.StateStore
import co.intact.argos.protocol.Policy
import kotlinx.coroutines.test.TestScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentCoordinatorTest {
    private var now = 1_000_000L
    private var saved = AgentStatus()
    private val applied = mutableListOf<DeviceConfig>()
    private val navigated = mutableListOf<AgentMode>()

    private val dao =
        object : AuditDao {
            override suspend fun insert(event: AuditEvent) = 1L

            override suspend fun recent(limit: Int) = emptyList<AuditEvent>()

            override suspend fun pendingUpload(limit: Int) = emptyList<AuditEvent>()

            override suspend fun markUploaded(ids: List<Long>) = Unit

            override suspend fun deleteOlderThan(before: Long) = 0

            override suspend fun countByType(type: String) = 0
        }

    private fun coordinator(
        owner: Boolean = true,
        canEnterKiosk: Boolean = true,
    ): AgentCoordinator {
        val store =
            object : StateStore {
                override fun load() = saved

                override fun save(status: AgentStatus) {
                    saved = status
                }
            }
        return AgentCoordinator(
            controller = AgentStateController(StateMachine({ now }) { 30 }, store, AuditLog(dao, TestScope())),
            engine = PolicyEngine({ applied += it }, "agente", "home", keepUsbDebugging = true),
            policy = { Policy(version = 0, kiosk = Policy.Kiosk("app", listOf("app"))) },
            isDeviceOwner = { owner },
            canEnterKiosk = { canEnterKiosk },
            effects =
                object : AgentEffects {
                    override fun sync(status: AgentStatus) = Unit

                    override fun navigate(status: AgentStatus) {
                        navigated += status.mode
                    }
                },
            audit = { _, _, _ -> },
        )
    }

    @Test
    fun alQuedarComoDeviceOwnerEntraEnKiosco() {
        val coordinator = coordinator()
        coordinator.start()
        coordinator.start()
        assertEquals(AgentMode.KIOSK, coordinator.status.mode)
        assertEquals(listOf(AgentMode.PROVISIONING, AgentMode.KIOSK), navigated)
        assertEquals(2, applied.size) // aprovisionando y kiosco; el segundo start no repite
    }

    @Test
    fun sinDeviceOwnerNoHaceNada() {
        coordinator(owner = false).start()
        assertEquals(AgentMode.UNMANAGED, saved.mode)
        assertTrue(applied.isEmpty())
    }

    @Test
    fun sinFormaDeSalirNoEntraAlKiosco() {
        val coordinator = coordinator(canEnterKiosk = false)
        coordinator.start()
        assertEquals(AgentMode.PROVISIONING, coordinator.status.mode)
    }

    @Test
    fun unProcesoNuevoReaplicaLaPoliticaGuardadaSinMoverLaPantalla() {
        saved = AgentStatus(AgentMode.KIOSK)
        coordinator().start()
        assertEquals(1, applied.size)
        assertTrue(navigated.isEmpty())
    }

    @Test
    fun elReinicioTerminaElMantenimiento() {
        saved = AgentStatus(AgentMode.MAINTENANCE, now + 60_000, MaintenanceVia.SIGNED_QR)
        val coordinator = coordinator()
        coordinator.dispatch(AgentEvent.Boot)
        assertEquals(AgentMode.KIOSK, coordinator.status.mode)
    }

    @Test
    fun unMantenimientoVencidoVuelveAlKioscoAlArrancarElProceso() {
        saved = AgentStatus(AgentMode.MAINTENANCE, now - 1, MaintenanceVia.HMAC_CODE)
        val coordinator = coordinator()
        coordinator.start()
        assertEquals(AgentMode.KIOSK, coordinator.status.mode)
    }
}
