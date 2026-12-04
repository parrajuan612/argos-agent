package co.intact.argos.agent

import android.app.admin.DevicePolicyManager
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle

/**
 * Nombres (nunca valores) de los extras del QR de aprovisionamiento, para auditoría.
 * El token de enrolamiento es secreto y no se escribe en la auditoría.
 */
fun adminExtrasKeys(intent: Intent): List<String> {
    val bundle =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(
                DevicePolicyManager.EXTRA_PROVISIONING_ADMIN_EXTRAS_BUNDLE,
                PersistableBundle::class.java,
            )
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(DevicePolicyManager.EXTRA_PROVISIONING_ADMIN_EXTRAS_BUNDLE)
        }
    return bundle?.keySet()?.sorted().orEmpty()
}
