package co.intact.argos.agent

import co.intact.argos.agent.audit.AuditActor
import co.intact.argos.agent.audit.AuditResult
import co.intact.argos.agent.audit.AuditType
import co.intact.argos.agent.policy.PolicyEngine
import co.intact.argos.agent.state.AgentEvent
import co.intact.argos.agent.state.AgentMode
import co.intact.argos.agent.state.AgentStateController
import co.intact.argos.agent.state.AgentStatus
import co.intact.argos.agent.state.Transition
import co.intact.argos.protocol.Policy

/** Lo que pasa fuera del motor de política cuando cambia el estado; separado para probar en JVM. */
interface AgentEffects {
    /** Deja servicios, alarmas y avisos acordes al estado. No cambia lo que se ve. */
    fun sync(status: AgentStatus)

    /** Lleva la pantalla a la del estado nuevo. */
    fun navigate(status: AgentStatus)
}

/** Une máquina de estados, política y efectos: todo cambio de estado pasa por [dispatch]. */
class AgentCoordinator(
    private val controller: AgentStateController,
    private val engine: PolicyEngine,
    private val policy: () -> Policy,
    private val isDeviceOwner: () -> Boolean,
    /** §5: se entra al kiosco solo después de enrolar; sin llaves del servidor no habría cómo salir. */
    private val canEnterKiosk: () -> Boolean,
    private val effects: AgentEffects,
    private val audit: (type: String, detail: String, result: String) -> Unit,
) {
    val status: AgentStatus get() = controller.status.value

    private var restored = false

    /**
     * Idempotente; se llama al arrancar el proceso y desde los puntos de entrada. Avanza el
     * aprovisionamiento y, una vez por proceso, reaplica la política del estado guardado (§5).
     */
    @Synchronized
    fun start() {
        if (!isDeviceOwner()) return
        dispatch(AgentEvent.Tick)
        val before = status
        if (status.mode == AgentMode.UNMANAGED) dispatch(AgentEvent.DeviceOwnerGranted)
        if (status.mode == AgentMode.PROVISIONING && canEnterKiosk()) dispatch(AgentEvent.ProvisioningCompleted)
        if (!restored && status == before) {
            applyPolicy(status)
            effects.sync(status)
        }
        restored = true
    }

    @Synchronized
    fun dispatch(
        event: AgentEvent,
        actor: String = AgentStateController.actorFor(event),
    ): Transition {
        val transition = controller.dispatch(event, actor)
        if (transition.next != transition.previous) {
            if (isDeviceOwner()) applyPolicy(transition.next)
            effects.sync(transition.next)
            if (transition.modeChanged) effects.navigate(transition.next)
        }
        return transition
    }

    /** Llegó una política nueva: se aplica al estado actual sin cambiar de estado. */
    @Synchronized
    fun policyChanged() {
        if (!isDeviceOwner()) return
        applyPolicy(status)
        effects.sync(status)
    }

    private fun applyPolicy(status: AgentStatus) {
        try {
            val current = policy()
            if (engine.apply(current, status.mode) != null) {
                audit(AuditType.POLICY_APPLIED, "version=${current.version} modo=${status.mode}", AuditResult.OK)
            }
        } catch (e: SecurityException) {
            audit(AuditType.POLICY_APPLIED, "modo=${status.mode} actor=${AuditActor.SYSTEM} ${e.message}", AuditResult.FAILED)
        }
    }
}
