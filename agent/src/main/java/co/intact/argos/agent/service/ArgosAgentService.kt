package co.intact.argos.agent.service

import android.app.Service
import android.app.admin.DevicePolicyManager
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.RemoteCallbackList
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
import co.intact.argos.agent.security.CallerCheck

/**
 * Servicio AIDL para la app Argos (SDD §9.5). Cada método verifica primero al llamador;
 * si no está en trustedCallers lanza SecurityException y deja evento AIDL_CALLER_REJECTED.
 * F1: identidad, token y modos son stubs; se completan en F2–F4.
 */
class ArgosAgentService : Service() {
    private val listeners = RemoteCallbackList<IAgentListener>()

    @Volatile private var busy = false

    @Volatile private var unsyncedCount = 0

    @Volatile private var lastSyncAt = 0L

    private val binder =
        object : IArgosAgent.Stub() {
            override fun getApiVersion(): Int {
                enforceTrustedCaller("getApiVersion")
                return ArgosAgentApi.API_VERSION
            }

            override fun getDeviceIdentity(): DeviceIdentity {
                enforceTrustedCaller("getDeviceIdentity")
                // F3: deviceId/tenantId salen del enrolamiento.
                return DeviceIdentity(deviceId = "", tenantId = "", serial = "", enrolled = false)
            }

            override fun getState(): AgentState {
                enforceTrustedCaller("getState")
                // F2: la máquina de estados define el modo; en F1 solo se distingue si ya es Device Owner.
                val dpm = getSystemService(DevicePolicyManager::class.java)
                val mode =
                    if (dpm.isDeviceOwnerApp(packageName)) AgentState.MODE_PROVISIONING else AgentState.MODE_UNMANAGED
                return AgentState(mode = mode, policyVersion = 0, leaseExpiresAt = 0)
            }

            override fun getDeviceToken(cb: ITokenCallback?) {
                enforceTrustedCaller("getDeviceToken")
                cb?.onError(ArgosAgentApi.ERROR_NOT_ENROLLED, "El equipo aún no está enrolado")
            }

            override fun setBusy(
                busy: Boolean,
                reason: String?,
            ) {
                enforceTrustedCaller("setBusy")
                this@ArgosAgentService.busy = busy
            }

            override fun setSyncStatus(
                unsyncedCount: Int,
                lastSyncAt: Long,
            ) {
                enforceTrustedCaller("setSyncStatus")
                this@ArgosAgentService.unsyncedCount = unsyncedCount
                this@ArgosAgentService.lastSyncAt = lastSyncAt
            }

            override fun requestMaintenance() {
                val caller = enforceTrustedCaller("requestMaintenance")
                // F2: abre la pantalla de reto (QR firmado / código HMAC).
                agentApp.auditLog.log(
                    AuditType.MAINTENANCE_REQUESTED,
                    AuditActor.LOCAL,
                    "paquete=$caller",
                    AuditResult.NOT_IMPLEMENTED,
                )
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
        listeners.kill()
        super.onDestroy()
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
