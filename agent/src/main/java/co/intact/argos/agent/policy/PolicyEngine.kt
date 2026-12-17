package co.intact.argos.agent.policy

import co.intact.argos.agent.state.AgentMode
import co.intact.argos.protocol.Policy

/** Lo que el motor necesita de DevicePolicyManager; separado para probar el plan en JVM. */
fun interface DeviceAdminGateway {
    fun apply(config: DeviceConfig)
}

/**
 * Traduce política + estado a la configuración del equipo (SDD §5, §9.1, §17).
 * - KIOSCO: solo app Argos + lista blanca, sin barra de estado, sin keyguard, todas las restricciones.
 * - MANTENIMIENTO: barra de estado habilitada y lock task liberado; siguen prohibidos restablecer,
 *   desinstalar agente/app Argos y agregar cuentas o usuarios.
 * - BLOQUEADO: solo el agente.
 * `keepUsbDebugging` (builds debug) gana sobre la política: es la vía de rescate de la pistola de pruebas.
 */
class PolicyEngine(
    private val gateway: DeviceAdminGateway,
    private val agentPackage: String,
    private val homeActivity: String,
    private val keepUsbDebugging: Boolean,
) {
    fun plan(
        policy: Policy,
        mode: AgentMode,
    ): DeviceConfig? {
        if (mode == AgentMode.UNMANAGED) return null
        val r = policy.restrictions
        val full =
            buildSet {
                if (r.disallowFactoryReset) add(UserRestriction.FACTORY_RESET)
                if (r.disallowSafeBoot) add(UserRestriction.SAFE_BOOT)
                if (r.disallowUsbDebugging && !keepUsbDebugging) add(UserRestriction.DEBUGGING_FEATURES)
                if (r.disallowInstallUnknownSources) add(UserRestriction.INSTALL_UNKNOWN_SOURCES)
                if (r.disallowAddUser) add(UserRestriction.ADD_USER)
                if (r.disallowModifyAccounts) add(UserRestriction.MODIFY_ACCOUNTS)
                if (r.disallowUsbFileTransfer) add(UserRestriction.USB_FILE_TRANSFER)
            }
        // En mantenimiento el técnico usa ajustes y otras apps, pero lo crítico sigue prohibido (§5).
        val maintenance =
            full.filterTo(mutableSetOf()) {
                it in setOf(UserRestriction.FACTORY_RESET, UserRestriction.ADD_USER, UserRestriction.MODIFY_ACCOUNTS)
            }
        val features =
            policy.kiosk.lockTaskFeatures
                .mapNotNull { name -> LockTaskFeature.entries.firstOrNull { it.name == name } }
                .toSet()
        val kioskPackages = (listOf(agentPackage) + policy.kiosk.allowedPackages).distinct()
        val base =
            DeviceConfig(
                lockTaskPackages = kioskPackages,
                lockTaskFeatures = features,
                persistentHome = homeActivity,
                statusBarDisabled = policy.kiosk.statusBarDisabled,
                keyguardDisabled = true,
                restrictions = full,
                autoTimeRequired = r.autoTimeRequired,
                timeZone = policy.deviceTimezone.ifBlank { null },
                uninstallBlocked = listOf(agentPackage, policy.kiosk.homePackage).distinct(),
                organizationName = policy.branding.orgName,
                lockScreenInfo = policy.branding.lockScreenInfo,
                appRestrictions = policy.appConfig,
            )
        return when (mode) {
            AgentMode.UNMANAGED -> null
            // Aprovisionando: marca, hora y protección del agente, pero todavía sin kiosco ni HOME fijo.
            AgentMode.PROVISIONING ->
                base.copy(
                    lockTaskPackages = emptyList(),
                    lockTaskFeatures = emptySet(),
                    persistentHome = null,
                    statusBarDisabled = false,
                    keyguardDisabled = false,
                )
            AgentMode.KIOSK -> base
            // Lista de lock task vacía: Android saca del kiosco a las tareas que estuvieran fijadas.
            AgentMode.MAINTENANCE ->
                base.copy(
                    lockTaskPackages = emptyList(),
                    lockTaskFeatures = emptySet(),
                    statusBarDisabled = false,
                    keyguardDisabled = true,
                    restrictions = maintenance,
                )
            AgentMode.LOCKED ->
                base.copy(lockTaskPackages = listOf(agentPackage), lockTaskFeatures = emptySet(), statusBarDisabled = true)
        }
    }

    /** Aplica la configuración del estado. Devuelve lo aplicado (para auditoría) o null si no aplica. */
    fun apply(
        policy: Policy,
        mode: AgentMode,
    ): DeviceConfig? = plan(policy, mode)?.also(gateway::apply)
}
