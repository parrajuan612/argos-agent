package co.intact.argos.agent.provisioning

import android.app.Activity
import android.app.admin.DevicePolicyManager
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import co.intact.argos.agent.BuildConfig
import co.intact.argos.agent.DeviceTelemetry
import co.intact.argos.agent.R
import co.intact.argos.agent.agentApp
import co.intact.argos.agent.api.ArgosAgentApi
import co.intact.argos.agent.state.AgentMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Pantalla de aprovisionamiento con marca Intact (SDD §5 APROVISIONANDO, §17).
 * En F1 muestra si el agente ya es Device Owner y la auditoría reciente; los pasos de
 * enrolamiento, política y app Argos se completan en F3–F5.
 */
class ProvisioningActivity : Activity() {
    private val uiScope: CoroutineScope = MainScope()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_provisioning)
        findViewById<TextView>(R.id.version).text =
            getString(R.string.agent_version, BuildConfig.VERSION_NAME, ArgosAgentApi.API_VERSION)
    }

    override fun onResume() {
        super.onResume()
        agentApp.coordinator.start()
        val dpm = getSystemService(DevicePolicyManager::class.java)
        renderSteps(
            listOf(
                R.string.step_device_owner to dpm.isDeviceOwnerApp(packageName),
                R.string.step_enroll to agentApp.identity.enrolled,
                R.string.step_policy to (agentApp.coordinator.status.mode == AgentMode.KIOSK),
                R.string.step_argos_app to
                    DeviceTelemetry.appVersion(this, agentApp.policy().kiosk.homePackage).isNotEmpty(),
            ),
        )
        uiScope.launch {
            val events = withContext(Dispatchers.IO) { agentApp.auditLog.recent(AUDIT_ROWS) }
            val fmt = SimpleDateFormat("dd/MM HH:mm:ss", Locale.ROOT)
            findViewById<TextView>(R.id.audit).text =
                if (events.isEmpty()) {
                    getString(R.string.audit_empty)
                } else {
                    events.joinToString("\n") { "${fmt.format(Date(it.ts))}  ${it.type} · ${it.actor} · ${it.result}" }
                }
        }
    }

    override fun onDestroy() {
        uiScope.cancel()
        super.onDestroy()
    }

    private fun renderSteps(steps: List<Pair<Int, Boolean>>) {
        val container = findViewById<LinearLayout>(R.id.steps)
        container.removeAllViews()
        for ((label, done) in steps) {
            val row = layoutInflater.inflate(R.layout.item_step, container, false)
            row.findViewById<TextView>(R.id.step_label).setText(label)
            row.findViewById<TextView>(R.id.step_status).apply {
                setText(if (done) R.string.step_done else R.string.step_pending)
                setTextColor(getColor(if (done) R.color.intact_ok else R.color.intact_muted))
            }
            container.addView(row)
        }
    }

    private companion object {
        const val AUDIT_ROWS = 10
    }
}
