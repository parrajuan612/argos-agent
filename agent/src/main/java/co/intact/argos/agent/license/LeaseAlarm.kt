package co.intact.argos.agent.license

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import co.intact.argos.agent.agentApp

/** Despierta al agente cuando la licencia entra en aviso o vence, aunque no haya red. Reloj monotónico. */
object LeaseAlarm {
    fun schedule(
        context: Context,
        delayMillis: Long,
    ) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val at = SystemClock.elapsedRealtime() + delayMillis.coerceAtLeast(MIN_DELAY)
        val intent = pending(context)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, intent)
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, intent)
        }
    }

    private fun pending(context: Context) =
        PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, LeaseReceiver::class.java).setAction(LeaseReceiver.ACTION_CHECK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private const val MIN_DELAY = 1_000L
}

class LeaseReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action == ACTION_CHECK) context.agentApp.leaseGuard.check()
    }

    companion object {
        const val ACTION_CHECK = "co.intact.argos.agent.action.LEASE_CHECK"
    }
}
