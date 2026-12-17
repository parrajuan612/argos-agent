package co.intact.argos.protocol

import kotlinx.serialization.Serializable

// Actualización remota (F5, §9.3).

/**
 * Manifiesto firmado de una versión de un paquete en un canal. El agente solo instala lo que cumple todo:
 * firma del servidor, `versionCode` mayor, `sha256` del archivo y certificado del APK igual a [signingCertSha256].
 */
@Serializable
data class ReleaseManifest(
    val channel: String,
    val packageName: String,
    val versionCode: Long,
    val versionName: String = "",
    /** Absoluta (https) o relativa a la URL del servidor del agente. */
    val url: String,
    /** SHA-256 del APK, hex en minúsculas. */
    val sha256: String,
    /** SHA-256 del certificado con el que debe venir firmado el APK, hex en mayúsculas sin separadores. */
    val signingCertSha256: String,
    /** Versión mínima del agente para instalar esto; 0 = cualquiera. */
    val minAgentVersion: Long = 0,
    /** Porcentaje de equipos que lo reciben (0–100); cada equipo cae siempre en el mismo grupo. */
    val rollout: Int = 100,
)

@Serializable
data class ReleasesResponse(
    /** [SignedDocument] de tipo [SignedDocument.RELEASE], uno por paquete. */
    val releases: List<String>,
)

@Serializable
data class PublishReleaseResponse(
    val sha256: String,
    val versionCode: Long,
)
