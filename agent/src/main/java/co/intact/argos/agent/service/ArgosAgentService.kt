package co.intact.argos.agent.service

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.RemoteCallbackList
import android.os.RemoteException
import android.widget.Toast
import co.intact.argos.agent.DeviceTelemetry
import co.intact.argos.agent.R
import co.intact.argos.agent.agentApp
import co.intact.argos.agent.api.AgentState
import co.intact.argos.agent.api.ArgosAgentApi
import co.intact.argos.agent.api.DeviceIdentity
import co.intact.argos.agent.api.IAgentListener
import co.intact.argos.agent.api.IArgosAgent
import co.intact.argos.agent.api.ITokenCallback
import co.intact.argos.agent.audit.AuditActor
import co.intact.argos.agent.audit.AuditResult
import co.intact.argos.agent.audit.AuditType
import co.intact.argos.agent.identity.NotEnrolledException
import co.intact.argos.agent.identity.DeviceToken
import co.intact.argos.agent.net.ApiException
import co.intact.argos.agent.unlock.ChallengeActivity
import co.intact.argos.agent.security.CallerCheck
import co.intact.argos.agent.state.AgentMode
import co.intact.argos.agent.state.AgentStatus
import kotlinx.coroutines.launch
import java.io.IOException
import java.security.GeneralSecurityException

/**
 * Servicio AIDL para la app Argos (SDD §9.5). Cada método verifica primero al llamador;
 * si no está en trustedCallers lanza SecurityException y deja evento AIDL_CALLER_REJECTED.
 */
class ArgosAgentService : Service() {
    private val listeners = RemoteCallbackList<IAgentListener>()

    private val statusListener: (AgentStatus) -> Unit = { status ->
        synchronized(listeners) {
            val count = listeners.beginBroadcast()
            repeat(count) { i ->
                try {
                    listeners.getBroadcastItem(i).onStateChanged(status.toApi())
                } catch (_: RemoteException) {
                    // El cliente murió; RemoteCallbackList lo retira solo.
                }
            }
            listeners.finishBroadcast()
        }
    }

    private val leaseListener: (Long) -> Unit = { expiresAt ->
        synchronized(listeners) {
            val count = listeners.beginBroadcast()
            repeat(count) { i ->
                try {
                    listeners.getBroadcastItem(i).onLeaseWarning(expiresAt)
                } catch (_: RemoteException) {
                    // El cliente murió; RemoteCallbackList lo retira solo.
                }
            }
            listeners.finishBroadcast()
        }
    }

    private var wasMaintenance = false

    private val maintenanceListener: (AgentStatus) -> Unit = { status ->
        val active = status.mode == AgentMode.MAINTENANCE
        if (active != wasMaintenance) {
            wasMaintenance = active
            broadcast { it.onMaintenanceStateChanged(active) }
        }
    }

    private fun broadcast(call: (IAgentListener) -> Unit) {
        synchronized(listeners) {
            val count = listeners.beginBroadcast()
            repeat(count) { i ->
                try {
                    call(listeners.getBroadcastItem(i))
                } catch (_: RemoteException) {
                    // El cliente murió; RemoteCallbackList lo retira solo.
                }
            }
            listeners.finishBroadcast()
        }
    }

    override fun onCreate() {
        super.onCreate()
        agentApp.statusListeners.add(maintenanceListener)
        agentApp.statusListeners.add(statusListener)
        agentApp.leaseListeners.add(leaseListener)
    }

    private fun AgentStatus.toApi() =
        AgentState(
            mode = mode.apiValue,
            policyVersion = agentApp.policy().version,
            leaseExpiresAt = agentApp.licenses.expiresAt,
            agentVersionCode = agentApp.versionCode,
        )

    private val binder =
        object : IArgosAgent.Stub() {
            override fun getApiVersion(): Int {
                enforceTrustedCaller("getApiVersion")
                return ArgosAgentApi.API_VERSION
            }

            override fun getDeviceIdentity(): DeviceIdentity {
                enforceTrustedCaller("getDeviceIdentity")
                val current = agentApp.identity.identity
                return DeviceIdentity(
                    deviceId = current?.deviceId.orEmpty(),
                    tenantId = current?.tenantId.orEmpty(),
                    serial = DeviceTelemetry.serial(),
                    enrolled = current != null,
                )
            }

            override fun getState(): AgentState {
                enforceTrustedCaller("getState")
                agentApp.coordinator.start()
                return agentApp.coordinator.status.toApi()
            }

            override fun getDeviceToken(cb: ITokenCallback?) {
                enforceTrustedCaller("getDeviceToken")
                if (cb != null) agentApp.appScope.launch { deliverToken(cb) }
            }

            override fun refreshToken(
                rejectedToken: String?,
                cb: ITokenCallback?,
            ) {
                enforceTrustedCaller("refreshToken")
                if (cb != null) agentApp.appScope.launch { deliverToken(cb) { agentApp.identity.refresh(rejectedToken.orEmpty()) } }
            }

            override fun setBusy(
                busy: Boolean,
                reason: String?,
            ) {
                enforceTrustedCaller("setBusy")
                agentApp.appReport.busy = busy
            }

            override fun setSyncStatus(
                unsyncedCount: Int,
                lastSyncAt: Long,
            ) {
                enforceTrustedCaller("setSyncStatus")
                agentApp.appReport.unsyncedCount = unsyncedCount
                agentApp.appReport.lastSyncAt = lastSyncAt
            }

            override fun requestMaintenance() {
                val caller = enforceTrustedCaller("requestMaintenance")
                val identity = Binder.clearCallingIdentity()
                try {
                    agentApp.coordinator.start()
                    val locked = agentApp.coordinator.status.mode == AgentMode.LOCKED
                    agentApp.auditLog.log(
                        AuditType.MAINTENANCE_REQUESTED,
                        AuditActor.LOCAL,
                        "paquete=$caller",
                        if (locked) AuditResult.REJECTED else AuditResult.OK,
                    )
                    // Abre directo la pantalla del reto; si la app está en medio de una tarea, avisa antes de salir.
                    if (!locked) {
                        if (agentApp.appReport.busy) {
                            Toast.makeText(this@ArgosAgentService, R.string.maintenance_busy_warning, Toast.LENGTH_LONG).show()
                        }
                        startActivity(
                            Intent(this@ArgosAgentService, ChallengeActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                } finally {
                    Binder.restoreCallingIdentity(identity)
                }
            }

            override fun registerListener(l: IAgentListener?) {
                enforceTrustedCaller("registerListener")
                if (l != null) listeners.register(l)
            }

            override fun unregisterListener(l: IAgentListener?) {
                enforceTrustedCaller("unregisterListener")
                if (l != null) listeners.unregister(l)
            }
        }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onDestroy() {
        agentApp.statusListeners.remove(maintenanceListener)
        agentApp.statusListeners.remove(statusListener)
        agentApp.leaseListeners.remove(leaseListener)
        listeners.kill()
        super.onDestroy()
    }

    private fun deliverToken(
        cb: ITokenCallback,
        fetch: () -> DeviceToken = { agentApp.identity.token() },
    ) {
        try {
            try {
                val token = fetch()
                cb.onToken(token.value, token.expiresAt)
            } catch (e: NotEnrolledException) {
                cb.onError(ArgosAgentApi.ERROR_NOT_ENROLLED, e.message)
            } catch (e: ApiException) {
                if (e.status in REVOKED_STATUSES) {
                    cb.onError(ArgosAgentApi.ERROR_REVOKED, e.message)
                    broadcast { it.onEnrollmentLost() }
                } else {
                    cb.onError(ArgosAgentApi.ERROR_NETWORK, e.message)
                }
            } catch (e: IOException) {
                cb.onError(ArgosAgentApi.ERROR_NETWORK, e.message)
            } catch (e: GeneralSecurityException) {
                cb.onError(ArgosAgentApi.ERROR_INTERNAL, e.javaClass.simpleName)
            }
        } catch (_: RemoteException) {
            // El cliente murió antes de recibir la respuesta.
        }
    }

    private companion object {
        /** Respuestas con las que el servidor dice que no conoce o ya no acepta al equipo. */
        val REVOKED_STATUSES = setOf(401, 403, 404)
    }

    /** Devuelve el paquete autorizado o lanza SecurityException (y audita el rechazo). */
    private fun enforceTrustedCaller(method: String): String {
        val uid = Binder.getCallingUid()
        return when (val check = agentApp.callerVerifier.verify(uid)) {
            is CallerCheck.Allowed -> check.packageName
            is CallerCheck.Rejected -> {
                agentApp.auditLog.log(
                    AuditType.AIDL_CALLER_REJECTED,
                    AuditActor.LOCAL,
                    "metodo=$method uid=$uid paquetes=${check.packages} certs=${check.signers}",
                    AuditResult.REJECTED,
                )
                throw SecurityException("Llamador no autorizado: uid=$uid")
            }
        }
    }
}
