package co.intact.argos.agent.policy

import android.Manifest
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.UserManager
import android.util.Log
import androidx.core.content.edit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import co.intact.argos.agent.kiosk.KioskHomeActivity

/**
 * Aplica un [DeviceConfig] con DevicePolicyManager. Cada llamada de DPM es idempotente, así que se aplica
 * todo siempre (también tras reiniciar o salir de mantenimiento, §6.4) sin comparar con el estado anterior.
 */
class AndroidDeviceAdminGateway(
    private val context: Context,
    private val dpm: DevicePolicyManager,
    private val admin: ComponentName,
) : DeviceAdminGateway {
    override fun apply(config: DeviceConfig) {
        grantOwnPermissions()
        IntactWallpaper.apply(context)
        setHomeEnabled(config.persistentHome)
        dpm.setOrganizationName(admin, config.organizationName)
        dpm.setDeviceOwnerLockScreenInfo(admin, config.lockScreenInfo)
        applyTime(config)
        applyRestrictions(config.restrictions)
        config.uninstallBlocked.forEach { pkg -> dpm.setUninstallBlocked(admin, pkg, true) }
        applyAppRestrictions(config.appRestrictions)

        dpm.setLockTaskPackages(admin, config.lockTaskPackages.toTypedArray())
        dpm.setLockTaskFeatures(admin, config.lockTaskFeatures.fold(0) { flags, f -> flags or f.flag() })
        dpm.clearPackagePersistentPreferredActivities(admin, admin.packageName)
        config.persistentHome?.let { activity ->
            val filter =
                IntentFilter(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_HOME)
                    addCategory(Intent.CATEGORY_DEFAULT)
                }
            dpm.addPersistentPreferredActivity(admin, filter, ComponentName(admin.packageName, activity))
        }
        dpm.setStatusBarDisabled(admin, config.statusBarDisabled)
        if (!dpm.setKeyguardDisabled(admin, config.keyguardDisabled)) {
            // Android lo rechaza si hay PIN/contraseña de pantalla; las pistolas no deben tenerla.
            Log.w(TAG, "setKeyguardDisabled(${config.keyguardDisabled}) rechazado por el sistema")
        }
    }

    /** Cámara para el QR y notificación de mantenimiento, sin diálogos dentro del kiosco. */
    private fun grantOwnPermissions() {
        val permissions =
            buildList {
                add(Manifest.permission.CAMERA)
                add(Manifest.permission.READ_PHONE_STATE)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
            }
        permissions.forEach {
            dpm.setPermissionGrantState(admin, admin.packageName, it, DevicePolicyManager.PERMISSION_GRANT_STATE_GRANTED)
        }
    }

    private fun setHomeEnabled(activity: String?) {
        val state =
            if (activity != null) {
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            } else {
                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
            }
        context.packageManager.setComponentEnabledSetting(
            ComponentName(context, KioskHomeActivity::class.java),
            state,
            PackageManager.DONT_KILL_APP,
        )
    }

    private fun applyTime(config: DeviceConfig) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            dpm.setAutoTimeEnabled(admin, config.autoTimeRequired)
            config.timeZone?.let { zone ->
                // setTimeZone exige la zona automática apagada; la fija la política (deviceTimezone).
                dpm.setAutoTimeZoneEnabled(admin, false)
                if (!dpm.setTimeZone(admin, zone)) Log.w(TAG, "setTimeZone($zone) rechazado")
            }
        } else {
            @Suppress("DEPRECATION")
            dpm.setAutoTimeRequired(admin, config.autoTimeRequired)
        }
    }

    /** La app Argos las lee con RestrictionsManager. Los paquetes que dejan de estar en la política quedan sin configuración. */
    private fun applyAppRestrictions(wanted: Map<String, JsonObject>) {
        val prefs = context.createDeviceProtectedStorageContext().getSharedPreferences("agent_app_config", Context.MODE_PRIVATE)
        val before = prefs.getStringSet(MANAGED, emptySet()).orEmpty()
        for (pkg in before - wanted.keys) dpm.setApplicationRestrictions(admin, pkg, Bundle())
        for ((pkg, values) in wanted) dpm.setApplicationRestrictions(admin, pkg, values.toBundle())
        prefs.edit { putStringSet(MANAGED, wanted.keys) }
    }

    private fun applyRestrictions(wanted: Set<UserRestriction>) {
        for (restriction in UserRestriction.entries) {
            for (key in restriction.keys()) {
                if (restriction in wanted) dpm.addUserRestriction(admin, key) else dpm.clearUserRestriction(admin, key)
            }
        }
    }

    private fun UserRestriction.keys(): List<String> =
        when (this) {
            UserRestriction.FACTORY_RESET -> listOf(UserManager.DISALLOW_FACTORY_RESET)
            UserRestriction.SAFE_BOOT -> listOf(UserManager.DISALLOW_SAFE_BOOT)
            UserRestriction.DEBUGGING_FEATURES -> listOf(UserManager.DISALLOW_DEBUGGING_FEATURES)
            UserRestriction.INSTALL_UNKNOWN_SOURCES ->
                listOf(UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES, UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY)
            UserRestriction.ADD_USER -> listOf(UserManager.DISALLOW_ADD_USER)
            UserRestriction.MODIFY_ACCOUNTS -> listOf(UserManager.DISALLOW_MODIFY_ACCOUNTS)
            UserRestriction.USB_FILE_TRANSFER -> listOf(UserManager.DISALLOW_USB_FILE_TRANSFER)
        }

    private fun LockTaskFeature.flag(): Int =
        when (this) {
            LockTaskFeature.SYSTEM_INFO -> DevicePolicyManager.LOCK_TASK_FEATURE_SYSTEM_INFO
            LockTaskFeature.NOTIFICATIONS -> DevicePolicyManager.LOCK_TASK_FEATURE_NOTIFICATIONS
            LockTaskFeature.HOME -> DevicePolicyManager.LOCK_TASK_FEATURE_HOME
            LockTaskFeature.OVERVIEW -> DevicePolicyManager.LOCK_TASK_FEATURE_OVERVIEW
            LockTaskFeature.GLOBAL_ACTIONS -> DevicePolicyManager.LOCK_TASK_FEATURE_GLOBAL_ACTIONS
            LockTaskFeature.KEYGUARD -> DevicePolicyManager.LOCK_TASK_FEATURE_KEYGUARD
        }

    private companion object {
        const val TAG = "ArgosPolicy"
        const val MANAGED = "managed_packages"
    }
}

/** Tipos que admite una configuración administrada: texto, booleano, entero, decimal y lista de textos. */
internal fun JsonObject.toBundle(): Bundle =
    Bundle().also { bundle ->
        for ((key, value) in this) {
            when {
                value is JsonPrimitive && value.isString -> bundle.putString(key, value.content)
                value is JsonPrimitive && value.booleanOrNull != null -> bundle.putBoolean(key, value.boolean)
                value is JsonPrimitive && value.longOrNull != null ->
                    value.long.let { if (it in Int.MIN_VALUE..Int.MAX_VALUE) bundle.putInt(key, it.toInt()) else bundle.putLong(key, it) }
                value is JsonPrimitive && value.doubleOrNull != null -> bundle.putDouble(key, value.double)
                value is JsonArray && value.all { it is JsonPrimitive && it.isString } ->
                    bundle.putStringArray(key, value.map { (it as JsonPrimitive).content }.toTypedArray())
                else -> Log.w("ArgosPolicy", "Valor no admitido en appConfig: $key")
            }
        }
    }
