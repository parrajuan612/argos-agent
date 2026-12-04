package co.intact.argos.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * Política administrada (SDD §9.1). Los nombres de campo son los del JSON del SDD.
 * F2 la usa local (DevPolicy del agente); en F4 llega firmada desde el servidor.
 * Valores por defecto = decisiones cerradas de §15.
 */
@Serializable
data class Policy(
    val version: Long,
    val tenantId: String = "",
    val kiosk: Kiosk,
    val restrictions: Restrictions = Restrictions(),
    val wifi: List<Wifi> = emptyList(),
    val appConfig: Map<String, JsonObject> = emptyMap(),
    val maintenance: Maintenance = Maintenance(),
    val lease: Lease = Lease(),
    val heartbeat: Heartbeat = Heartbeat(),
    val updates: Updates = Updates(),
    val branding: Branding = Branding(),
    /** Zona horaria que el agente fija en el equipo (agregado en F2; las pistolas vienen en Asia/Shanghai). */
    val deviceTimezone: String = "America/Bogota",
    val trustedCallers: Map<String, List<String>> = emptyMap(),
) {
    @Serializable
    data class Kiosk(
        val homePackage: String,
        val allowedPackages: List<String>,
        val lockTaskFeatures: List<String> = listOf("GLOBAL_ACTIONS"),
        val statusBarDisabled: Boolean = true,
    )

    @Serializable
    data class Restrictions(
        val disallowFactoryReset: Boolean = true,
        val disallowSafeBoot: Boolean = true,
        val disallowUsbDebugging: Boolean = true,
        val disallowInstallUnknownSources: Boolean = true,
        val disallowAddUser: Boolean = true,
        val disallowModifyAccounts: Boolean = true,
        val disallowUsbFileTransfer: Boolean = true,
        val autoTimeRequired: Boolean = true,
    )

    @Serializable
    data class Wifi(
        val ssid: String,
        val security: String,
        val passwordRef: String,
    )

    @Serializable
    data class Maintenance(
        val maxMinutes: Int = 30,
    )

    @Serializable
    data class Lease(
        val enforced: Boolean = false,
        val days: Int = 7,
    )

    @Serializable
    data class Heartbeat(
        val intervalMinutes: Int = 15,
    )

    @Serializable
    data class Updates(
        val channel: String = "stable",
        val window: String = "23:00-04:00",
        val timezone: String = "America/Bogota",
        val requireCharging: Boolean = false,
        val minBatteryPct: Int = 30,
    )

    @Serializable
    data class Branding(
        val orgName: String = "Intact Solutions",
        val supportPhone: String = "+57 313 4963159",
        val lockScreenInfo: String = "Equipo de Intact Solutions · Soporte: +57 313 4963159",
    )

    companion object {
        private val json =
            Json {
                ignoreUnknownKeys = true
                encodeDefaults = true
            }

        fun parse(text: String): Policy = json.decodeFromString(serializer(), text)

        fun Policy.toJson(): String = json.encodeToString(serializer(), this)
    }
}
