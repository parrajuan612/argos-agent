package co.intact.argos.agent.policy

import kotlinx.serialization.json.JsonObject

/** Restricciones de usuario de Android que controla la política (§9.1 `restrictions`). */
enum class UserRestriction {
    FACTORY_RESET,
    SAFE_BOOT,
    DEBUGGING_FEATURES,
    INSTALL_UNKNOWN_SOURCES,
    ADD_USER,
    MODIFY_ACCOUNTS,
    USB_FILE_TRANSFER,
}

/** Funciones del sistema permitidas dentro de lock task (`kiosk.lockTaskFeatures`). */
enum class LockTaskFeature {
    SYSTEM_INFO,
    NOTIFICATIONS,
    HOME,
    OVERVIEW,
    GLOBAL_ACTIONS,
    KEYGUARD,
}

/**
 * Configuración completa que debe tener el equipo en un estado dado. Es un valor: la misma política y
 * el mismo estado producen exactamente la misma configuración, y aplicarla dos veces no cambia nada (§9.1).
 */
data class DeviceConfig(
    val lockTaskPackages: List<String>,
    val lockTaskFeatures: Set<LockTaskFeature>,
    /** HOME persistente: la actividad del agente que arranca primero y restaura el estado. Null = sin fijar. */
    val persistentHome: String?,
    val statusBarDisabled: Boolean,
    val keyguardDisabled: Boolean,
    val restrictions: Set<UserRestriction>,
    val autoTimeRequired: Boolean,
    val timeZone: String?,
    val uninstallBlocked: List<String>,
    val organizationName: String,
    val lockScreenInfo: String,
    /** Configuración administrada por paquete (`appConfig`, §9.1). */
    val appRestrictions: Map<String, JsonObject> = emptyMap(),
)
