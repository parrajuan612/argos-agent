package co.intact.argos.agent

import android.app.admin.DevicePolicyManager
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import co.intact.argos.agent.identity.PendingEnrollment

/**
 * Nombres (nunca valores) de los extras del QR de aprovisionamiento, para auditoría.
 * El token de enrolamiento es secreto y no se escribe en la auditoría.
 */
fun adminExtrasKeys(intent: Intent): List<String> = adminExtras(intent)?.keySet()?.sorted().orEmpty()

/** Enrolamiento que traen los extras del QR (`enrollmentToken`, `apiUrl`, §12), o null. */
fun enrollmentFromExtras(intent: Intent): PendingEnrollment? {
    val extras = adminExtras(intent) ?: return null
    val token = extras.getString("enrollmentToken").orEmpty()
    val apiUrl = extras.getString("apiUrl").orEmpty()
    return if (token.isEmpty() || apiUrl.isEmpty()) null else PendingEnrollment(token, apiUrl)
}

private fun adminExtras(intent: Intent): PersistableBundle? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        intent.getParcelableExtra(
            DevicePolicyManager.EXTRA_PROVISIONING_ADMIN_EXTRAS_BUNDLE,
            PersistableBundle::class.java,
        )
    } else {
        @Suppress("DEPRECATION")
        intent.getParcelableExtra(DevicePolicyManager.EXTRA_PROVISIONING_ADMIN_EXTRAS_BUNDLE)
    }
