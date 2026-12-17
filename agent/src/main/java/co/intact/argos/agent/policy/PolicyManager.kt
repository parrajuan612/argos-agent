package co.intact.argos.agent.policy

import android.content.Context
import androidx.core.content.edit
import co.intact.argos.protocol.Policy
import co.intact.argos.protocol.SignedDocument

/** Última política buena, tal como la firmó el servidor. */
interface PolicyStore {
    var signed: String?
}

class PrefsPolicyStore(
    context: Context,
) : PolicyStore {
    private val prefs =
        context.createDeviceProtectedStorageContext().getSharedPreferences("agent_policy", Context.MODE_PRIVATE)

    override var signed: String?
        get() = prefs.getString(KEY, null)
        set(value) {
            // commit: la política debe quedar escrita antes de aplicarla.
            prefs.edit(commit = true) { putString(KEY, value) }
        }

    private companion object {
        const val KEY = "signed"
    }
}

/**
 * Política vigente (§9.1). Solo se acepta una firmada por el servidor, del cliente del equipo y de versión
 * mayor a la que ya tiene; si llega otra cosa se conserva la anterior. Sin política del servidor rige [fallback].
 */
class PolicyManager(
    private val store: PolicyStore,
    private val fallback: () -> Policy,
    private val serverKeys: () -> List<ByteArray>,
    private val tenantId: () -> String?,
) {
    sealed interface Outcome {
        data class Accepted(
            val version: Long,
        ) : Outcome

        data class Rejected(
            val reason: String,
        ) : Outcome
    }

    private var cached: Policy? = null

    fun current(): Policy = stored() ?: fallback()

    /** Versión de la política del servidor que rige; 0 si todavía no hay ninguna. */
    val version: Long get() = stored()?.version ?: 0

    @Synchronized
    fun accept(signed: String): Outcome {
        val tenant = tenantId() ?: return Outcome.Rejected(NOT_ENROLLED)
        val policy =
            SignedDocument.verify(serverKeys(), SignedDocument.POLICY, Policy.serializer(), signed)
                ?: return Outcome.Rejected(BAD_SIGNATURE)
        if (policy.tenantId != tenant) return Outcome.Rejected(OTHER_TENANT)
        if (policy.version <= version) return Outcome.Rejected(OLD_VERSION)
        store.signed = signed
        cached = policy
        return Outcome.Accepted(policy.version)
    }

    /** Solo para desarrollo: al enrolar de nuevo se parte sin política del servidor. */
    @Synchronized
    fun reset() {
        store.signed = null
        cached = null
    }

    /** Se vuelve a verificar al leerla: lo guardado solo vale mientras las llaves y el cliente coincidan. */
    @Synchronized
    private fun stored(): Policy? {
        cached?.let { return it }
        val tenant = tenantId() ?: return null
        val signed = store.signed ?: return null
        val policy = SignedDocument.verify(serverKeys(), SignedDocument.POLICY, Policy.serializer(), signed)
        return policy?.takeIf { it.tenantId == tenant }?.also { cached = it }
    }

    companion object {
        const val NOT_ENROLLED = "sin_enrolar"
        const val BAD_SIGNATURE = "firma_invalida"
        const val OTHER_TENANT = "otro_cliente"
        const val OLD_VERSION = "version_vieja"
    }
}
