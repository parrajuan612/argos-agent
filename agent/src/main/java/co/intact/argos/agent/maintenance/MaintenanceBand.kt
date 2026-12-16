package co.intact.argos.agent.maintenance

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import co.intact.argos.agent.R

/**
 * Banda "Modo técnico" (§5): notificación fija con cuenta regresiva y "Terminar", y alarma exacta al vencer.
 * La alarma usa el reloj monotónico: cambiar la hora del equipo no alarga el mantenimiento.
 * No hace falta un servicio: el sistema pinta la cuenta regresiva y la alarma despierta al agente.
 */
object MaintenanceBand {
    private const val CHANNEL = "maintenance"
    private const val ID = 1

    fun show(
        context: Context,
        until: Long,
    ) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val at = SystemClock.elapsedRealtime() + (until - System.currentTimeMillis()).coerceAtLeast(0)
        val expired = command(context, MaintenanceReceiver.ACTION_EXPIRED)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarms.canScheduleExactAlarms()) {
            alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, expired)
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, expired)
        }

        val notifications = context.getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(
            NotificationChannel(
                CHANNEL,
                context.getString(R.string.maintenance_title),
                NotificationManager.IMPORTANCE_HIGH,
            ),
        )
        val end =
            Notification.Action
                .Builder(
                    null,
                    context.getString(R.string.maintenance_end),
                    command(context, MaintenanceReceiver.ACTION_END),
                ).build()
        notifications.notify(
            ID,
            Notification
                .Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle(context.getString(R.string.maintenance_title))
                .setContentText(context.getString(R.string.maintenance_text))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
                .setWhen(until)
                .setShowWhen(true)
                .addAction(end)
                .build(),
        )
    }

    fun hide(context: Context) {
        context.getSystemService(AlarmManager::class.java).cancel(command(context, MaintenanceReceiver.ACTION_EXPIRED))
        context.getSystemService(NotificationManager::class.java).cancel(ID)
    }

    private fun command(
        context: Context,
        action: String,
    ): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            0,
            Intent(context, MaintenanceReceiver::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
}
