package co.intact.argos.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Cuerpos del contrato del agente (SDD §10); documentados en docs/agent-api.md. Tiempos en ms epoch. */
val ApiJson =
    Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

@Serializable
data class EnrollRequest(
    val enrollmentToken: String,
    /** Llave EC P-256 del equipo (SubjectPublicKeyInfo, base64). Firma el reto de autenticación. */
    val publicKey: String,
    /** Llave RSA del equipo, solo para recibir cifrado el secreto de §6.3. */
    val encryptionKey: String,
    /** Cadena de certificados de atestación (DER, base64). Vacía si el hardware no la soporta. */
    val attestation: List<String> = emptyList(),
    val serial: String = "",
    val model: String = "",
)

@Serializable
data class EnrollResponse(
    val deviceId: String,
    val tenantId: String,
    /** Llave pública Ed25519 del servidor (base64url); el agente la fija. */
    val serverKey: String,
    /** Secreto HMAC cifrado con [EnrollRequest.encryptionKey] ([SecretEnvelope]). */
    val encryptedSecret: String,
    val serverTime: Long,
)

@Serializable
data class ChallengeRequest(
    val deviceId: String,
)

@Serializable
data class ChallengeResponse(
    val nonce: String,
)

@Serializable
data class TokenRequest(
    val deviceId: String,
    val nonce: String,
    /** ECDSA-SHA256 de [authMessage] con la llave del equipo (base64). */
    val signature: String,
)

@Serializable
data class TokenResponse(
    val token: String,
    val expiresAt: Long,
    val serverTime: Long,
)

/** Lo que el equipo firma para autenticarse; el prefijo evita reutilizar la firma en otro contexto. */
fun authMessage(
    deviceId: String,
    nonce: String,
): ByteArray = "ARGOS-AUTH:$deviceId:$nonce".toByteArray(Charsets.UTF_8)

@Serializable
data class AuditRecord(
    val ts: Long,
    val type: String,
    val actor: String,
    val detail: String,
    val result: String,
)

@Serializable
data class HeartbeatRequest(
    val state: String,
    val agentVersion: String,
    /** Versión de la app Argos instalada; vacía si no está. */
    val appVersion: String = "",
    val policyVersion: Long = 0,
    val batteryPct: Int = -1,
    val freeStorageBytes: Long = -1,
    /** dBm; null sin Wi-Fi. */
    val wifiRssi: Int? = null,
    val unsyncedCount: Int = 0,
    val lastSyncAt: Long = 0,
    val events: List<AuditRecord> = emptyList(),
)

@Serializable
data class HeartbeatResponse(
    val serverTime: Long,
    /** Versión vigente; 0 si el cliente no tiene política publicada. */
    val policyVersion: Long = 0,
    /** Licencia renovada ([SignedDocument.LICENSE]). */
    val license: String? = null,
    /** Comandos pendientes, cada uno firmado ([SignedDocument.COMMAND]). */
    val commands: List<String> = emptyList(),
)

@Serializable
data class EnrollmentTokenRequest(
    val tenantId: String,
)

@Serializable
data class EnrollmentTokenResponse(
    val enrollmentToken: String,
    val expiresAt: Long,
)

@Serializable
data class UnlockTokenRequest(
    val challenge: String,
    val durationMinutes: Int = 30,
)

@Serializable
data class UnlockTokenResponse(
    val token: String,
    /** Solo para las duraciones que admite el código numérico (§6.3). */
    val code: String? = null,
)
