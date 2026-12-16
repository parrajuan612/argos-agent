package co.intact.argos.agent

import android.annotation.SuppressLint
import android.app.Application
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.provider.Settings
import android.util.Log
import co.intact.argos.agent.audit.AuditActor
import co.intact.argos.agent.audit.AuditDatabase
import co.intact.argos.agent.audit.AuditLog
import co.intact.argos.agent.audit.AuditType
import co.intact.argos.agent.kiosk.KioskHomeActivity
import co.intact.argos.agent.policy.AndroidDeviceAdminGateway
import co.intact.argos.agent.policy.DevPolicy
import co.intact.argos.agent.policy.PolicyEngine
import co.intact.argos.agent.security.AndroidPackageSignatureSource
import co.intact.argos.agent.security.CallerVerifier
import co.intact.argos.agent.security.StaticTrustedCallers
import co.intact.argos.agent.state.AgentStateController
import co.intact.argos.agent.state.AgentStatus
import co.intact.argos.agent.state.PrefsStateStore
import co.intact.argos.agent.state.StateMachine
import co.intact.argos.agent.unlock.PrefsUnlockStore
import co.intact.argos.agent.unlock.UnlockVerifier
import co.intact.argos.protocol.Ed25519
import co.intact.argos.protocol.HmacCode
import co.intact.argos.protocol.Policy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.Base64
import java.util.concurrent.CopyOnWriteArraySet

/** Composición del agente: dependencias de vida igual a la del proceso. */
class ArgosAgentApp : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val auditLog: AuditLog by lazy {
        AuditLog(AuditDatabase.create(this).auditDao(), appScope, mirrorToLogcat = BuildConfig.DEBUG)
    }

    val callerVerifier: CallerVerifier by lazy {
        CallerVerifier(AndroidPackageSignatureSource(packageManager), StaticTrustedCallers(BuildConfig.TRUSTED_CALLERS))
    }

    /** F2: política local de desarrollo; en F4 llega firmada del servidor. */
    fun policy(): Policy = DevPolicy.current()

    /** Identidad temporal hasta el enrolamiento de F3. */
    val deviceId: String by lazy {
        @SuppressLint("HardwareIds")
        val androidId = Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID)
        "dev-" + androidId.orEmpty().take(8)
    }

    /** Quienes quieren enterarse de los cambios de estado (el servicio AIDL). */
    val statusListeners = CopyOnWriteArraySet<(AgentStatus) -> Unit>()

    private val unlockPublicKeys: List<ByteArray> by lazy {
        listOfNotNull(Ed25519.decodeKey(BuildConfig.DEV_UNLOCK_PUBLIC_KEY))
    }

    val unlockVerifier: UnlockVerifier by lazy {
        val secret = BuildConfig.DEV_DEVICE_SECRET.takeIf { it.isNotEmpty() }?.let { Base64.getUrlDecoder().decode(it) }
        UnlockVerifier(
            store = PrefsUnlockStore(this),
            deviceId = { deviceId },
            publicKeys = unlockPublicKeys,
            mac = secret?.let { key -> { data: ByteArray -> HmacCode.hmacSha256(key, data) } },
            maxMinutes = { policy().maintenance.maxMinutes },
            audit = { detail, result -> auditLog.log(AuditType.UNLOCK_ATTEMPT, AuditActor.LOCAL, detail, result) },
        )
    }

    val coordinator: AgentCoordinator by lazy {
        val dpm = getSystemService(DevicePolicyManager::class.java)
        val controller =
            AgentStateController(
                StateMachine(System::currentTimeMillis) { policy().maintenance.maxMinutes },
                PrefsStateStore(this),
                auditLog,
            )
        val engine =
            PolicyEngine(
                gateway = AndroidDeviceAdminGateway(this, dpm, AgentAdminReceiver.component(this)),
                agentPackage = packageName,
                homeActivity = KioskHomeActivity::class.java.name,
                keepUsbDebugging = BuildConfig.KEEP_USB_DEBUGGING,
            )
        AgentCoordinator(
            controller = controller,
            engine = engine,
            policy = ::policy,
            isDeviceOwner = { dpm.isDeviceOwnerApp(packageName) },
            // Debug es testOnly (se puede quitar por adb). Un release sin llaves quedaría sin salida.
            canEnterKiosk = BuildConfig.DEBUG || unlockPublicKeys.isNotEmpty(),
            effects = AndroidAgentEffects(this) { status -> statusListeners.forEach { it(status) } },
            audit = { type, detail, result ->
                if (BuildConfig.DEBUG) Log.d(AuditLog.TAG, "$type $detail $result")
                auditLog.log(type, AuditActor.SYSTEM, detail, result)
            },
        )
    }

    override fun onCreate() {
        super.onCreate()
        appScope.launch { auditLog.prune() }
        coordinator.start()
    }
}

val Context.agentApp: ArgosAgentApp
    get() = applicationContext as ArgosAgentApp
