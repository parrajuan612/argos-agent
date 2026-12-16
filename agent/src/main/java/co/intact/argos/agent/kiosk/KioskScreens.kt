package co.intact.argos.agent.kiosk

import android.app.Activity
import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.os.Build
import android.window.OnBackInvokedDispatcher

/** Fija la tarea actual (lock task) si la política lo permite y todavía no está fijada. */
fun Activity.pinIfPermitted() {
    val dpm = getSystemService(DevicePolicyManager::class.java)
    val activities = getSystemService(ActivityManager::class.java)
    if (dpm.isLockTaskPermitted(packageName) &&
        activities.lockTaskModeState == ActivityManager.LOCK_TASK_MODE_NONE
    ) {
        startLockTask()
    }
}

/** En las pantallas de kiosco y bloqueo "atrás" no hace nada. Antes de API 33 se sobrescribe onBackPressed. */
fun Activity.swallowBack() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) {}
    }
}
