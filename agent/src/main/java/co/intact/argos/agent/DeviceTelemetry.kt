package co.intact.argos.agent

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build

/** Lo que la app Argos reporta por AIDL (`setBusy`, `setSyncStatus`). */
class AppReport {
    @Volatile var busy = false

    @Volatile var unsyncedCount = 0

    @Volatile var lastSyncAt = 0L
}

/** Datos del equipo para el latido y el enrolamiento. */
object DeviceTelemetry {
    /** Requiere READ_PHONE_STATE, que el Device Owner se concede; si no, queda vacío. */
    @SuppressLint("HardwareIds", "MissingPermission")
    fun serial(): String =
        try {
            Build.getSerial().takeUnless { it == Build.UNKNOWN }.orEmpty()
        } catch (_: SecurityException) {
            ""
        }

    fun appVersion(
        context: Context,
        packageName: String,
    ): String =
        try {
            context.packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        } catch (_: PackageManager.NameNotFoundException) {
            ""
        }

    fun batteryPct(context: Context): Int =
        context.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)

    fun charging(context: Context): Boolean = context.getSystemService(BatteryManager::class.java).isCharging

    fun wifiRssi(context: Context): Int? {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val capabilities = connectivity.getNetworkCapabilities(connectivity.activeNetwork) ?: return null
        return capabilities.signalStrength.takeIf {
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                it != NetworkCapabilities.SIGNAL_STRENGTH_UNSPECIFIED
        }
    }
}
