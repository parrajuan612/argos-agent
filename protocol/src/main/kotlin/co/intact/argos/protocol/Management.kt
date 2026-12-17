package co.intact.argos.protocol

import kotlinx.serialization.Serializable

// Administración remota (F4): licencia (§7), comandos (§9.2) y política (§9.1). Tiempos en ms epoch.

/** Licencia firmada: si [expiresAt] pasa sin renovarse, el equipo se bloquea (§7). */
@Serializable
data class License(
    val deviceId: String,
    val tenantId: String,
    val issuedAt: Long,
    val expiresAt: Long,
)

@Serializable
enum class CommandType {
    LOCK,
    UNLOCK,
    START_MAINTENANCE,
    END_MAINTENANCE,
    SYNC_POLICY,
    CHECK_UPDATE,
    RESET_APP_DATA,
    WIPE,
    REBOOT,
    COLLECT_DIAGNOSTICS,
}

/**
 * Comando firmado. Lleva el equipo (no sirve en otro) y vence; el agente recuerda el [id]
 * para no ejecutarlo dos veces.
 */
@Serializable
data class Command(
    val id: String,
    val deviceId: String,
    val type: CommandType,
    val issuedAt: Long,
    val expiresAt: Long,
    val durationMinutes: Int? = null,
    val message: String = "",
    /** Ejecutar aunque la app Argos esté ocupada o tenga datos sin sincronizar. */
    val force: Boolean = false,
)

@Serializable
enum class CommandStatus {
    DONE,

    /** Una salvaguarda lo impidió (p. ej. datos sin sincronizar). */
    REFUSED,
    FAILED,
}

@Serializable
data class CommandAck(
    val status: CommandStatus,
    val detail: String = "",
)

@Serializable
data class CommandRequest(
    val type: CommandType,
    val durationMinutes: Int? = null,
    val message: String = "",
    val force: Boolean = false,
    /** Obligatorio en WIPE: el ID del equipo, escrito de nuevo. */
    val confirm: String = "",
)

@Serializable
data class CommandResponse(
    val id: String,
    val expiresAt: Long,
)

@Serializable
data class PolicyResponse(
    /** [SignedDocument] de tipo [SignedDocument.POLICY]. */
    val policy: String,
)

@Serializable
data class PublishPolicyResponse(
    val version: Long,
)

/** Auditoría que no cupo en el latido. */
@Serializable
data class EventsRequest(
    val events: List<AuditRecord>,
)

/**
 * Contraseñas Wi-Fi de un equipo. La política es igual para todo el cliente y no puede llevar secretos; estas van
 * aparte, cada una cifrada con la llave pública del equipo ([SecretEnvelope]), y el conjunto firmado.
 */
@Serializable
data class WifiSecrets(
    val deviceId: String,
    val tenantId: String,
    /** `passwordRef` de la política → contraseña cifrada (base64). */
    val secrets: Map<String, String>,
)

@Serializable
data class WifiSecretsResponse(
    /** [SignedDocument] de tipo [SignedDocument.WIFI]. */
    val secrets: String,
)

@Serializable
data class PutWifiSecretRequest(
    val password: String,
)

@Serializable
data class PutWifiSecretResponse(
    val ref: String,
)
