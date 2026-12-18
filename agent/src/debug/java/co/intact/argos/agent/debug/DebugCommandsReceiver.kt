package co.intact.argos.agent.debug

import android.app.admin.DevicePolicyManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.work.WorkManager
import co.intact.argos.agent.AgentAdminReceiver
import co.intact.argos.agent.agentApp
import co.intact.argos.agent.identity.PendingEnrollment
import co.intact.argos.agent.net.AgentWork
import co.intact.argos.agent.state.AgentEvent
import co.intact.argos.agent.state.EndCause
import co.intact.argos.agent.state.LockReason
import co.intact.argos.agent.unlock.PrefsUnlockStore
import co.intact.argos.agent.unlock.UnlockState
import co.intact.argos.agent.unlock.enterMaintenance

/**
 * Solo debug, para automatizar verify-f2. Exige android.permission.DUMP, que solo tiene adb shell.
 * `adb shell am broadcast -n co.intact.argos.agent/.debug.DebugCommandsReceiver --es cmd status`
 * El resultado sale como dato del broadcast y en logcat (ArgosDebug).
 */
class DebugCommandsReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val app = context.agentApp
        val command = intent.getStringExtra("cmd")
        app.coordinator.start()
        val value = intent.getStringExtra("value").orEmpty()
        val extra =
            when (command) {
                // value = "http://localhost:8080|<token>". Vuelve a enrolar aunque ya lo estuviera.
                "enroll" -> {
                    app.identity.reset()
                    app.policies.reset()
                    app.coordinator.policyChanged() // la local vuelve a regir también en el equipo
                    PrefsUnlockStore(context).save(UnlockState())
                    app.requestEnrollment(PendingEnrollment(value.substringAfter('|'), value.substringBefore('|')))
                    "pedido"
                }
                // Olvida la política del servidor: vuelve a regir la local de desarrollo (y se aplica).
                "policyreset" -> {
                    app.policies.reset()
                    app.coordinator.policyChanged()
                    "ok"
                }
                // Intervalo, en minutos, con el que quedó programado el latido periódico.
                "schedule" ->
                    "periodicMin=" +
                        WorkManager
                            .getInstance(context)
                            .getWorkInfosForUniqueWork(AgentWork.HEARTBEAT)
                            .get()
                            .firstOrNull()
                            ?.periodicityInfo
                            ?.repeatIntervalMillis
                            ?.div(60_000)
                "heartbeat" -> "pedido".also { app.heartbeatNow() }
                // value = paquete. Lo que la política dejó aplicado en el equipo (sin espacios, para leerlo en scripts).
                "policyinfo" -> {
                    val dpm = context.getSystemService(DevicePolicyManager::class.java)
                    val restrictions = dpm.getApplicationRestrictions(AgentAdminReceiver.component(context), value)
                    "phone=${app.policy().branding.supportPhone.replace(' ', '_')} " +
                        "lockInfo=${dpm.deviceOwnerLockScreenInfo.toString().replace(' ', '_')} " +
                        "app=" + restrictions.keySet().sorted().joinToString(",") { "$it:${restrictions.get(it)}" }
                }
                // value = true|false: la app Argos dice que está ocupada (setBusy).
                "busy" -> value.toBoolean().also { app.appReport.busy = it }.toString()
                "lock" -> app.coordinator.dispatch(AgentEvent.Lock(LockReason.ADMIN, value)).rejection
                "unlock" -> app.coordinator.dispatch(AgentEvent.Unlock).rejection
                "end" -> app.coordinator.dispatch(AgentEvent.EndMaintenance(EndCause.USER)).rejection
                "qr" -> app.unlockVerifier.submitQr(value).also { app.enterMaintenance(it) }.toString()
                "code" -> app.unlockVerifier.submitCode(value).also { app.enterMaintenance(it) }.toString()
                else -> null
            }
        val result =
            "mode=${app.coordinator.status.mode} device=${app.deviceId} enrolled=${app.identity.enrolled} policy=${app.policies.version} " +
                "challenge=${app.unlockVerifier.challengeText()} result=${extra.orEmpty()}"
        Log.i("ArgosDebug", result)
        resultData = result
    }
}
