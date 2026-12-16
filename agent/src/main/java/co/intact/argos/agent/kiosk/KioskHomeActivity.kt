package co.intact.argos.agent.kiosk

import android.annotation.SuppressLint
import android.app.Activity
import android.app.ActivityOptions
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import co.intact.argos.agent.R
import co.intact.argos.agent.agentApp
import co.intact.argos.agent.state.AgentEvent
import co.intact.argos.agent.state.AgentMode
import co.intact.argos.agent.state.EndCause

/**
 * HOME persistente del equipo (§5): es lo primero que arranca.
 * KIOSCO: fija el kiosco y abre la app Argos. MANTENIMIENTO: lanzador para el técnico.
 * BLOQUEADO: cede a [LockedActivity].
 */
class KioskHomeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_kiosk_home)
        swallowBack()
        findViewById<View>(R.id.logo).setOnSecretTaps { startActivity(Intent(this, AgentPanelActivity::class.java)) }
    }

    @Deprecated("Solo para API < 33")
    @SuppressLint("MissingSuperCall", "GestureBackNavigation")
    override fun onBackPressed() = Unit

    override fun onResume() {
        super.onResume()
        agentApp.coordinator.start()
        render()
    }

    private fun render() {
        val status = agentApp.coordinator.status
        val message = findViewById<TextView>(R.id.message)
        val tools = findViewById<LinearLayout>(R.id.tools)
        tools.removeAllViews()
        when (status.mode) {
            AgentMode.LOCKED -> {
                startActivity(Intent(this, LockedActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            AgentMode.MAINTENANCE -> {
                message.setText(R.string.maintenance_title)
                renderTools(tools)
            }
            AgentMode.KIOSK -> {
                pinIfPermitted()
                if (!openArgosApp()) message.setText(R.string.kiosk_app_missing)
            }
            AgentMode.UNMANAGED, AgentMode.PROVISIONING -> message.setText(R.string.kiosk_preparing)
        }
    }

    private fun openArgosApp(): Boolean {
        val home = agentApp.policy().kiosk.homePackage
        val intent = packageManager.getLaunchIntentForPackage(home) ?: return false
        val options = ActivityOptions.makeBasic().setLockTaskEnabled(true)
        startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), options.toBundle())
        return true
    }

    private fun renderTools(container: LinearLayout) {
        fun button(
            label: String,
            action: () -> Unit,
        ) {
            container.addView(
                Button(this).apply {
                    text = label
                    setOnClickListener { action() }
                },
            )
        }
        button(getString(R.string.maintenance_end)) {
            agentApp.coordinator.dispatch(AgentEvent.EndMaintenance(EndCause.USER))
        }
        button(getString(R.string.tool_settings)) { startActivity(Intent(Settings.ACTION_SETTINGS)) }
        button(getString(R.string.tool_wifi)) { startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) }
        val launchable = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        packageManager
            .queryIntentActivities(launchable, 0)
            .filter { it.activityInfo.packageName != packageName }
            .map { it.loadLabel(packageManager).toString() to it.activityInfo }
            .sortedBy { it.first.lowercase() }
            .forEach { (label, info) ->
                button(label) {
                    startActivity(
                        Intent(launchable)
                            .setClassName(info.packageName, info.name)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            }
    }
}
