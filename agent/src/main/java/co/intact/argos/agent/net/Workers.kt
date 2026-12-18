package co.intact.argos.agent.net

import android.content.Context
import android.os.UserManager
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import co.intact.argos.agent.agentApp
import co.intact.argos.agent.identity.NotEnrolledException
import java.io.IOException
import java.security.GeneralSecurityException
import java.util.concurrent.TimeUnit

/** Trabajos en segundo plano. WorkManager necesita el usuario desbloqueado (no hay PIN: es inmediato). */
object AgentWork {
    const val HEARTBEAT = "heartbeat"
    private const val HEARTBEAT_NOW = "heartbeat-now"
    private const val ENROLL = "enroll"
    private const val UPDATES = "updates"
    private const val BACKOFF_SECONDS = 30L

    private fun manager(context: Context): WorkManager? =
        if (context.getSystemService(UserManager::class.java).isUserUnlocked) WorkManager.getInstance(context) else null

    /** Contra el mock por `adb reverse` el equipo puede no tener red: ahí no se exige. */
    private fun constraints(local: Boolean) =
        Constraints.Builder().setRequiredNetworkType(if (local) NetworkType.NOT_REQUIRED else NetworkType.CONNECTED).build()

    fun scheduleHeartbeat(
        context: Context,
        intervalMinutes: Int,
        local: Boolean,
    ) {
        val request =
            PeriodicWorkRequestBuilder<HeartbeatWorker>(intervalMinutes.toLong(), TimeUnit.MINUTES)
                .setConstraints(constraints(local))
                .build()
        manager(context)?.enqueueUniquePeriodicWork(HEARTBEAT, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    fun heartbeatNow(
        context: Context,
        local: Boolean,
    ) {
        val request = OneTimeWorkRequestBuilder<HeartbeatWorker>().setConstraints(constraints(local)).build()
        manager(context)?.enqueueUniqueWork(HEARTBEAT_NOW, ExistingWorkPolicy.REPLACE, request)
    }

    /** Busca versiones nuevas. [explicit] (un `CHECK_UPDATE`) ignora la ventana horaria. */
    fun checkUpdates(
        context: Context,
        local: Boolean,
        explicit: Boolean,
    ) {
        val request =
            OneTimeWorkRequestBuilder<UpdateWorker>()
                .setConstraints(constraints(local))
                .setInputData(workDataOf(UpdateWorker.EXPLICIT to explicit))
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
                .build()
        // Uno a la vez, y sin perder el pedido nuevo: si hay una pasada en curso, esta corre después.
        manager(context)?.enqueueUniqueWork(UPDATES, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
    }

    fun enroll(
        context: Context,
        local: Boolean,
    ) {
        val request =
            OneTimeWorkRequestBuilder<EnrollWorker>()
                .setConstraints(constraints(local))
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
                .build()
        manager(context)?.enqueueUniqueWork(ENROLL, ExistingWorkPolicy.REPLACE, request)
    }
}

class HeartbeatWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        try {
            applicationContext.agentApp.heartbeat.send()
            Result.success()
        } catch (_: NotEnrolledException) {
            Result.success()
        } catch (_: IOException) {
            // Sin red o servidor caído: lo pendiente sigue en la base y se reintenta.
            Result.retry()
        }
}

class UpdateWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        try {
            Log.i(TAG, applicationContext.agentApp.updates.check(inputData.getBoolean(EXPLICIT, false)).toString())
            Result.success()
        } catch (_: NotEnrolledException) {
            Result.success()
        } catch (_: IOException) {
            if (runAttemptCount < MAX_RETRIES) Result.retry() else Result.failure()
        }

    companion object {
        const val EXPLICIT = "explicit"
        private const val TAG = "ArgosUpdate"
        private const val MAX_RETRIES = 3
    }
}

class EnrollWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        try {
            applicationContext.agentApp.completeEnrollment()
            Result.success()
        } catch (e: ApiException) {
            // Un token rechazado no se arregla reintentando.
            if (e.status in CLIENT_ERRORS) Result.failure() else Result.retry()
        } catch (_: IOException) {
            Result.retry()
        } catch (_: GeneralSecurityException) {
            Result.failure()
        }

    private companion object {
        val CLIENT_ERRORS = 400..499
    }
}
