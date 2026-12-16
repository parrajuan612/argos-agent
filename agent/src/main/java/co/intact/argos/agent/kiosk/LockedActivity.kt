package co.intact.argos.agent.kiosk

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Bundle
import android.widget.TextView
import co.intact.argos.agent.R
import co.intact.argos.agent.agentApp
import co.intact.argos.agent.state.AgentMode
import co.intact.argos.agent.state.LockReason

/** Pantalla completa de BLOQUEADO (§5). Solo se sale cuando el estado cambia. */
class LockedActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_locked)
        swallowBack()
    }

    @Deprecated("Solo para API < 33")
    @SuppressLint("MissingSuperCall", "GestureBackNavigation")
    override fun onBackPressed() = Unit

    override fun onResume() {
        super.onResume()
        val status = agentApp.coordinator.status
        if (status.mode != AgentMode.LOCKED) {
            finish()
            return
        }
        pinIfPermitted()
        val reason =
            when (status.lockReason) {
                LockReason.LEASE_EXPIRED -> {
                    val days = agentApp.policy().lease.days
                    resources.getQuantityString(R.plurals.locked_reason_lease, days, days)
                }
                else -> getString(R.string.locked_reason_admin)
            }
        findViewById<TextView>(R.id.support).text =
            getString(R.string.locked_support, agentApp.policy().branding.supportPhone)
        findViewById<TextView>(R.id.details).text =
            listOf(reason, status.lockMessage, getString(R.string.device_id, agentApp.deviceId))
                .filter { it.isNotBlank() }
                .joinToString("\n")
    }
}
