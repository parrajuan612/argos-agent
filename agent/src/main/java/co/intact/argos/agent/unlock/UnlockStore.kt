package co.intact.argos.agent.unlock

import android.content.Context
import android.content.SharedPreferences

/** Reto pendiente y conteo de intentos; sobrevive a reinicios para que no se pueda burlar la espera. */
data class UnlockState(
    val nonce: String? = null,
    val nonceIssuedAt: Long = 0,
    val failures: Int = 0,
    val lockoutLevel: Int = 0,
    val lockoutUntil: Long = 0,
)

interface UnlockStore {
    fun load(): UnlockState

    fun save(state: UnlockState)
}

class PrefsUnlockStore(
    context: Context,
) : UnlockStore {
    private val prefs: SharedPreferences =
        context.createDeviceProtectedStorageContext().getSharedPreferences("agent_unlock", Context.MODE_PRIVATE)

    override fun load(): UnlockState =
        UnlockState(
            nonce = prefs.getString("nonce", null),
            nonceIssuedAt = prefs.getLong("nonce_issued_at", 0),
            failures = prefs.getInt("failures", 0),
            lockoutLevel = prefs.getInt("lockout_level", 0),
            lockoutUntil = prefs.getLong("lockout_until", 0),
        )

    override fun save(state: UnlockState) {
        val ok =
            prefs
                .edit()
                .putString("nonce", state.nonce)
                .putLong("nonce_issued_at", state.nonceIssuedAt)
                .putInt("failures", state.failures)
                .putInt("lockout_level", state.lockoutLevel)
                .putLong("lockout_until", state.lockoutUntil)
                .commit()
        check(ok) { "No se pudo persistir el estado del desbloqueo" }
    }
}
