package co.intact.argos.agent.unlock

import co.intact.argos.agent.audit.AuditResult
import co.intact.argos.agent.state.MaintenanceVia
import co.intact.argos.protocol.Challenge
import co.intact.argos.protocol.HmacCode
import co.intact.argos.protocol.UnlockToken
import co.intact.argos.protocol.UnlockVerification

sealed interface UnlockResult {
    data class Accepted(
        val durationMinutes: Int,
        val via: MaintenanceVia,
    ) : UnlockResult

    data class Rejected(
        val reason: String,
    ) : UnlockResult

    data class LockedOut(
        val remainingMillis: Long,
    ) : UnlockResult
}

/**
 * Desbloqueo local sin red (§6.2 y §6.3). El nonce es de un solo uso y vence con la misma vigencia del token.
 * 5 códigos fallidos cierran la pantalla de reto 15 min; cada nueva tanda duplica la espera.
 * Un QR rechazado solo se audita: su firma no se puede adivinar.
 */
class UnlockVerifier(
    private val store: UnlockStore,
    private val deviceId: () -> String,
    private val publicKeys: () -> List<ByteArray>,
    private val mac: () -> ((ByteArray) -> ByteArray)?,
    private val maxMinutes: () -> Int,
    private val audit: (detail: String, result: String) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    private val newNonce: () -> String = { Challenge.newNonce() },
    /** Hora del servidor conocida: con ella se valida el QR aunque el reloj del equipo esté atrasado. */
    private val serverClock: () -> Long = clock,
) {
    /** Nonce vigente; crea uno si no hay o venció. */
    @Synchronized
    fun currentNonce(): String {
        val state = store.load()
        val age = clock() - state.nonceIssuedAt
        if (state.nonce != null && age in 0..NONCE_TTL_MILLIS) return state.nonce
        val nonce = newNonce()
        store.save(state.copy(nonce = nonce, nonceIssuedAt = clock()))
        return nonce
    }

    fun challengeText(): String = Challenge.display(deviceId(), currentNonce())

    @Synchronized
    fun lockoutRemainingMillis(): Long = (store.load().lockoutUntil - clock()).coerceAtLeast(0)

    @Synchronized
    fun submitQr(text: String): UnlockResult {
        lockedOut("qr")?.let { return it }
        val verification =
            UnlockToken.verify(
                text = text,
                trustedKeys = publicKeys(),
                expectedDeviceId = deviceId(),
                expectedNonce = currentNonce(),
                maxDurationMinutes = maxMinutes(),
                nowSeconds = serverClock() / 1000,
            )
        return when (verification) {
            is UnlockVerification.Accepted -> accept(verification.token.durationMinutes, MaintenanceVia.SIGNED_QR)
            is UnlockVerification.Rejected -> {
                audit("via=qr motivo=${verification.reason}", AuditResult.REJECTED)
                UnlockResult.Rejected(verification.reason.name)
            }
        }
    }

    @Synchronized
    fun submitCode(code: String): UnlockResult {
        lockedOut("codigo")?.let { return it }
        val hmac = mac()
        if (hmac == null) {
            audit("via=codigo motivo=SIN_SECRETO", AuditResult.REJECTED)
            return UnlockResult.Rejected("SIN_SECRETO")
        }
        if (code.count(Char::isDigit) != HmacCode.DIGITS) return UnlockResult.Rejected("INCOMPLETO")
        val duration = HmacCode.match(hmac, currentNonce(), code, maxMinutes())
        if (duration != null) return accept(duration, MaintenanceVia.HMAC_CODE)

        val state = store.load()
        val failures = state.failures + 1
        if (failures < MAX_FAILURES) {
            store.save(state.copy(failures = failures))
            audit("via=codigo motivo=NO_COINCIDE intento=$failures/$MAX_FAILURES", AuditResult.REJECTED)
            return UnlockResult.Rejected("NO_COINCIDE")
        }
        val level = (state.lockoutLevel + 1).coerceAtMost(MAX_LOCKOUT_LEVEL)
        val wait = FIRST_LOCKOUT_MILLIS shl (level - 1)
        store.save(state.copy(failures = 0, lockoutLevel = level, lockoutUntil = clock() + wait))
        audit("via=codigo motivo=ESPERA minutos=${wait / 60_000}", AuditResult.REJECTED)
        return UnlockResult.LockedOut(wait)
    }

    private fun lockedOut(via: String): UnlockResult.LockedOut? {
        val remaining = lockoutRemainingMillis()
        if (remaining == 0L) return null
        audit("via=$via motivo=EN_ESPERA", AuditResult.REJECTED)
        return UnlockResult.LockedOut(remaining)
    }

    /** Consume el nonce (un solo uso) y reinicia el conteo. */
    private fun accept(
        minutes: Int,
        via: MaintenanceVia,
    ): UnlockResult {
        store.save(UnlockState())
        audit("via=$via duracion=$minutes", AuditResult.OK)
        return UnlockResult.Accepted(minutes, via)
    }

    companion object {
        const val MAX_FAILURES = 5
        const val FIRST_LOCKOUT_MILLIS = 15 * 60_000L
        const val NONCE_TTL_MILLIS = UnlockToken.MAX_VALIDITY_SECONDS * 1000
        private const val MAX_LOCKOUT_LEVEL = 10
    }
}
