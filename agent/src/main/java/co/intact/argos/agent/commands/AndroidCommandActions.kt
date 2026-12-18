package co.intact.argos.agent.commands

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

class AndroidCommandActions(
    private val dpm: DevicePolicyManager,
    private val admin: ComponentName,
    private val checkUpdate: () -> Unit,
    private val diagnostics: () -> String,
) : CommandActions {
    override fun resetAppData(packageName: String): Boolean {
        var succeeded = false
        val done = CountDownLatch(1)
        dpm.clearApplicationUserData(admin, packageName, Executor { it.run() }) { _, ok ->
            succeeded = ok
            done.countDown()
        }
        return done.await(TIMEOUT_SECONDS, TimeUnit.SECONDS) && succeeded
    }

    override fun reboot() = dpm.reboot(admin)

    override fun checkUpdate() = checkUpdate.invoke()

    override fun wipe() = dpm.wipeData(0)

    override fun diagnostics(): String = diagnostics.invoke()

    private companion object {
        const val TIMEOUT_SECONDS = 20L
    }
}
