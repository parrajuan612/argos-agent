package co.intact.argos.agent.kiosk

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.TextView
import co.intact.argos.agent.BuildConfig
import co.intact.argos.agent.R
import co.intact.argos.agent.agentApp
import co.intact.argos.agent.unlock.ChallengeActivity

/** Panel de información del agente (§5). Se abre con `requestMaintenance()`; 7 toques en el logo piden el reto. */
class AgentPanelActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_agent_panel)
        findViewById<View>(R.id.logo).setOnSecretTaps { startActivity(Intent(this, ChallengeActivity::class.java)) }
        findViewById<View>(R.id.sync).setOnClickListener { agentApp.heartbeatNow() }
        findViewById<View>(R.id.close).setOnClickListener { finish() }
    }

    override fun onResume() {
        super.onResume()
        findViewById<TextView>(R.id.info).text =
            getString(
                R.string.panel_info,
                agentApp.deviceId,
                BuildConfig.VERSION_NAME,
                agentApp.policy().branding.supportPhone,
            )
    }
}
