package co.intact.argos.agent.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import co.intact.argos.agent.agentApp
import co.intact.argos.agent.state.AgentEvent
import co.intact.argos.agent.state.EndCause
import co.intact.argos.agent.state.LockReason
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
        app.coordinator.start()
        val value = intent.getStringExtra("value").orEmpty()
        val extra =
            when (intent.getStringExtra("cmd")) {
                "lock" -> app.coordinator.dispatch(AgentEvent.Lock(LockReason.ADMIN, value)).rejection
                "unlock" -> app.coordinator.dispatch(AgentEvent.Unlock).rejection
                "end" -> app.coordinator.dispatch(AgentEvent.EndMaintenance(EndCause.USER)).rejection
                "qr" -> app.unlockVerifier.submitQr(value).also { app.enterMaintenance(it) }.toString()
                "code" -> app.unlockVerifier.submitCode(value).also { app.enterMaintenance(it) }.toString()
                else -> null
            }
        val result =
            "mode=${app.coordinator.status.mode} device=${app.deviceId} " +
                "challenge=${app.unlockVerifier.challengeText()} result=${extra.orEmpty()}"
        Log.i("ArgosDebug", result)
        resultData = result
    }
}
