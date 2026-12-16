package co.intact.argos.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * Token de desbloqueo local por QR (SDD §6.2), emitido por Intact y firmado con Ed25519.
 * Formato de texto (lo que lleva el QR): `ARGOS1.<base64url(JSON)>.<base64url(firma)>`.
 * La firma cubre los bytes del JSON tal como viajan, así que no hace falta JSON canónico.
 * Tiempos en segundos epoch.
 */
@Serializable
data class UnlockToken(
    @SerialName("did") val deviceId: String,
    @SerialName("nonce") val nonce: String,
    @SerialName("dur") val durationMinutes: Int,
    @SerialName("iat") val issuedAt: Long,
    @SerialName("exp") val expiresAt: Long,
) {
    companion object {
        const val PREFIX = "ARGOS1"

        /** Vigencia máxima de un token (§6.2: vence a los 10 min de emitido). */
        const val MAX_VALIDITY_SECONDS = 10 * 60L

        /** Tolerancia de reloj entre servidor y pistola. */
        const val CLOCK_SKEW_SECONDS = 2 * 60L

        private val json = Json { ignoreUnknownKeys = false }

        fun issue(
            privateKey: ByteArray,
            deviceId: String,
            nonce: String,
            durationMinutes: Int,
            nowSeconds: Long,
            validitySeconds: Long = MAX_VALIDITY_SECONDS,
        ): String {
            require(validitySeconds in 1..MAX_VALIDITY_SECONDS) { "Vigencia fuera de rango: $validitySeconds s" }
            val token = UnlockToken(deviceId, nonce, durationMinutes, nowSeconds, nowSeconds + validitySeconds)
            val payload = json.encodeToString(serializer(), token).toByteArray(Charsets.UTF_8)
            val signature = Ed25519.sign(privateKey, payload)
            return "$PREFIX.${Base64Url.encode(payload)}.${Base64Url.encode(signature)}"
        }

        /**
         * Verifica firma (contra cualquiera de las llaves fijadas: actual y "siguiente", §11.1), dispositivo,
         * nonce y vigencia. El uso único del nonce lo garantiza quien llama (el agente lo invalida al aceptarlo).
         */
        fun verify(
            text: String,
            trustedKeys: List<ByteArray>,
            expectedDeviceId: String,
            expectedNonce: String,
            maxDurationMinutes: Int,
            nowSeconds: Long,
        ): UnlockVerification {
            val parts = text.trim().split('.')
            if (parts.size != 3 || parts[0] != PREFIX) return UnlockVerification.Rejected(UnlockRejection.MALFORMED)
            val payload = Base64Url.decode(parts[1]) ?: return UnlockVerification.Rejected(UnlockRejection.MALFORMED)
            val signature = Base64Url.decode(parts[2]) ?: return UnlockVerification.Rejected(UnlockRejection.MALFORMED)
            if (trustedKeys.none { Ed25519.verify(it, payload, signature) }) {
                return UnlockVerification.Rejected(UnlockRejection.BAD_SIGNATURE)
            }
            val token =
                try {
                    json.decodeFromString(serializer(), payload.toString(Charsets.UTF_8))
                } catch (_: SerializationException) {
                    return UnlockVerification.Rejected(UnlockRejection.MALFORMED)
                } catch (_: IllegalArgumentException) {
                    return UnlockVerification.Rejected(UnlockRejection.MALFORMED)
                }
            val rejection =
                when {
                    token.deviceId != expectedDeviceId -> UnlockRejection.WRONG_DEVICE
                    token.nonce != expectedNonce -> UnlockRejection.WRONG_NONCE
                    token.expiresAt - token.issuedAt !in 1..MAX_VALIDITY_SECONDS -> UnlockRejection.BAD_VALIDITY
                    nowSeconds + CLOCK_SKEW_SECONDS < token.issuedAt -> UnlockRejection.NOT_YET_VALID
                    nowSeconds > token.expiresAt -> UnlockRejection.EXPIRED
                    token.durationMinutes !in 1..maxDurationMinutes -> UnlockRejection.BAD_DURATION
                    else -> null
                }
            return if (rejection ==
                null
            ) {
                UnlockVerification.Accepted(token)
            } else {
                UnlockVerification.Rejected(rejection, token)
            }
        }
    }
}

sealed interface UnlockVerification {
    data class Accepted(
        val token: UnlockToken,
    ) : UnlockVerification

    data class Rejected(
        val reason: UnlockRejection,
        val token: UnlockToken? = null,
    ) : UnlockVerification
}

enum class UnlockRejection {
    MALFORMED,
    BAD_SIGNATURE,
    WRONG_DEVICE,
    WRONG_NONCE,
    BAD_VALIDITY,
    NOT_YET_VALID,
    EXPIRED,
    BAD_DURATION,
}
