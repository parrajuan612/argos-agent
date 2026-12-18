package co.intact.argos.agent

import android.annotation.SuppressLint
import android.app.Application
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.pm.PackageManager
import co.intact.argos.protocol.HeartbeatRequest
import co.intact.argos.agent.net.HttpAgentApi
import co.intact.argos.agent.net.HeartbeatSender
import co.intact.argos.agent.net.ApiEndpointPolicy
import co.intact.argos.agent.net.AgentWork
import co.intact.argos.agent.net.AgentApi
import co.intact.argos.agent.identity.PrefsIdentityStore
import co.intact.argos.agent.identity.PendingEnrollment
import co.intact.argos.agent.identity.IdentityManager
import co.intact.argos.agent.identity.AndroidDeviceCrypto
import androidx.work.Configuration
import android.os.UserManager
import android.os.Build
import android.os.SystemClock
import android.net.Network
import android.net.ConnectivityManager
import android.provider.Settings
import android.util.Log
import co.intact.argos.agent.audit.AuditActor
import co.intact.argos.agent.audit.AuditDatabase
import co.intact.argos.agent.audit.AuditLog
import co.intact.argos.agent.audit.AuditType
import co.intact.argos.agent.commands.AndroidCommandActions
import co.intact.argos.agent.commands.CommandRunner
import co.intact.argos.agent.commands.PrefsSeenCommands
import co.intact.argos.agent.audit.AuditResult
import co.intact.argos.agent.kiosk.KioskHomeActivity
import co.intact.argos.agent.update.AndroidApkInspector
import co.intact.argos.agent.update.AndroidApkInstaller
import co.intact.argos.agent.update.DeviceConditions
import co.intact.argos.agent.update.PrefsUpdateStore
import co.intact.argos.agent.update.UpdateManager
import co.intact.argos.agent.wifi.AndroidWifiConfigurator
import co.intact.argos.agent.wifi.PrefsWifiStore
import co.intact.argos.agent.wifi.WifiSync
import android.net.wifi.WifiManager
import co.intact.argos.agent.identity.NotEnrolledException
import co.intact.argos.agent.license.LeaseAlarm
import co.intact.argos.agent.license.LeaseGuard
import co.intact.argos.agent.license.LicenseManager
import co.intact.argos.agent.license.PrefsLicenseStore
import co.intact.argos.agent.policy.AndroidDeviceAdminGateway
import co.intact.argos.agent.policy.DevPolicy
import co.intact.argos.agent.policy.PolicyEngine
import co.intact.argos.agent.policy.PolicyManager
import co.intact.argos.agent.policy.PolicySync
import co.intact.argos.agent.policy.PrefsPolicyStore
import co.intact.argos.agent.security.AndroidPackageSignatureSource
import co.intact.argos.agent.security.CallerVerifier
import co.intact.argos.agent.security.PolicyTrustedCallers
import co.intact.argos.agent.security.StaticTrustedCallers
import co.intact.argos.agent.state.AgentStateController
import co.intact.argos.agent.state.AgentStatus
import co.intact.argos.agent.state.PrefsStateStore
import co.intact.argos.agent.state.StateMachine
import co.intact.argos.agent.unlock.PrefsUnlockStore
import co.intact.argos.agent.unlock.UnlockVerifier
import co.intact.argos.protocol.Ed25519
import co.intact.argos.protocol.Policy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArraySet

/** Composición del agente: dependencias de vida igual a la del proceso. */
class ArgosAgentApp :
    Application(),
    Configuration.Provider {
    override val workManagerConfiguration: Configuration get() = Configuration.Builder().build()

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val database by lazy { AuditDatabase.create(this) }

    val auditLog: AuditLog by lazy {
        AuditLog(database.auditDao(), appScope, mirrorToLogcat = BuildConfig.DEBUG)
    }

    val callerVerifier: CallerVerifier by lazy {
        CallerVerifier(
            AndroidPackageSignatureSource(packageManager),
            PolicyTrustedCallers({ policy().trustedCallers }, StaticTrustedCallers(BuildConfig.TRUSTED_CALLERS)),
        )
    }

    private fun serverKeys() = listOfNotNull(identity.identity?.let { Ed25519.decodeKey(it.serverKey) })

    /** La del servidor, firmada, cuando ya hay una; mientras tanto la local de desarrollo. */
    val policies: PolicyManager by lazy {
        PolicyManager(
            store = PrefsPolicyStore(this),
            fallback = DevPolicy::current,
            serverKeys = ::serverKeys,
            tenantId = { identity.identity?.tenantId },
        )
    }

    fun policy(): Policy = policies.current()

    private val policySync: PolicySync by lazy {
        PolicySync(
            identity = identity,
            api = ::api,
            policies = policies,
            onAccepted = {
                coordinator.policyChanged()
                scheduleHeartbeat()
            },
            audit = { detail, result -> auditLog.log(AuditType.POLICY_REJECTED, AuditActor.REMOTE, detail, result) },
        )
    }

    private val wifiSync: WifiSync by lazy {
        WifiSync(
            store = PrefsWifiStore(this),
            policy = ::policy,
            api = { identity.identity?.apiUrl?.let(::api) },
            token = { identity.token().value },
            serverKeys = ::serverKeys,
            deviceId = { identity.identity?.deviceId },
            tenantId = { identity.identity?.tenantId },
            decrypt = deviceCrypto::decrypt,
            configurator = AndroidWifiConfigurator(this, getSystemService(WifiManager::class.java)),
            audit = { detail, result -> auditLog.log(AuditType.POLICY_APPLIED, AuditActor.SYSTEM, detail, result) },
        )
    }

    private fun syncPolicyAndWifi(serverVersion: Long) {
        policySync.sync(serverVersion)
        wifiSync.sync()
        identity.identity?.let { AgentWork.checkUpdates(this, isLocal(it.apiUrl), explicit = false) }
    }

    private fun checkUpdatesNow() {
        identity.identity?.let { AgentWork.checkUpdates(this, isLocal(it.apiUrl), explicit = true) }
    }

    val updates: UpdateManager by lazy {
        fun installed(packageName: String) =
            try {
                packageManager.getPackageInfo(packageName, 0).longVersionCode
            } catch (_: PackageManager.NameNotFoundException) {
                null
            }

        fun api() = api(identity.identity?.apiUrl ?: throw NotEnrolledException())
        UpdateManager(
            store = PrefsUpdateStore(this),
            serverKeys = ::serverKeys,
            policy = ::policy,
            agentPackage = packageName,
            agentVersionCode = { installed(packageName) ?: 0 },
            installedVersionCode = ::installed,
            deviceId = { identity.identity?.deviceId },
            conditions = {
                DeviceConditions(
                    busy = appReport.busy,
                    batteryPct = DeviceTelemetry.batteryPct(this),
                    charging = DeviceTelemetry.charging(this),
                    // Contra el mock local (adb reverse) la red del equipo no importa: no se baja nada por ella.
                    metered = getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered && identity.identity?.apiUrl?.let(::isLocal) != true,
                )
            },
            now = { identity.serverNow() },
            fetchReleases = { channel -> api().releases(identity.token().value, channel).releases },
            download = { url, to -> api().download(identity.token().value, url, to) },
            inspector = AndroidApkInspector(this),
            installer = AndroidApkInstaller(this),
            workDir = { File(cacheDir, "updates") },
            audit = { detail, result -> auditLog.log(AuditType.INSTALL, AuditActor.REMOTE, detail, result) },
            onPending = { packageName, versionCode -> updatePendingListeners.forEach { it(packageName, versionCode) } },
        )
    }

    private val endpoints by lazy {
        ApiEndpointPolicy(
            BuildConfig.API_PINS.split(',').map(String::trim).filter(String::isNotEmpty),
            BuildConfig.ALLOW_LOCAL_CLEARTEXT,
        )
    }

    private fun api(apiUrl: String): AgentApi = HttpAgentApi(apiUrl, endpoints)

    private val identityStore by lazy { PrefsIdentityStore(this) }

    private val deviceCrypto by lazy { AndroidDeviceCrypto() }

    val identity: IdentityManager by lazy {
        IdentityManager(
            store = identityStore,
            crypto = deviceCrypto,
            api = ::api,
            hardware = { IdentityManager.Hardware(DeviceTelemetry.serial(), Build.MODEL) },
            audit = { detail, result -> auditLog.log(AuditType.ENROLLMENT, AuditActor.SYSTEM, detail, result) },
            monotonic = SystemClock::elapsedRealtime,
            bootCount = { Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, 0) },
        )
    }

    /** El que asigna el servidor; antes de enrolar, uno temporal. */
    val deviceId: String
        get() = identity.identity?.deviceId ?: temporaryId

    private val temporaryId: String by lazy {
        @SuppressLint("HardwareIds")
        val androidId = Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID)
        "dev-" + androidId.orEmpty().take(8)
    }

    val appReport = AppReport()

    val heartbeat: HeartbeatSender by lazy {
        HeartbeatSender(identity, database.auditDao(), ::api, ::telemetry, ::syncPolicyAndWifi, ::runCommands, ::renewLicense)
    }

    val licenses: LicenseManager by lazy {
        LicenseManager(
            store = PrefsLicenseStore(this),
            serverKeys = ::serverKeys,
            deviceId = { identity.identity?.deviceId },
            tenantId = { identity.identity?.tenantId },
            clock = { identity.serverNow() },
        )
    }

    /** Quienes quieren enterarse de que la licencia está por vencer (el servicio AIDL). */
    val leaseListeners = CopyOnWriteArraySet<(Long) -> Unit>()

    /** Quienes quieren enterarse de que una versión espera para instalarse (el servicio AIDL). */
    val updatePendingListeners = CopyOnWriteArraySet<(String, Long) -> Unit>()

    val leaseGuard: LeaseGuard by lazy {
        LeaseGuard(
            licenses = licenses,
            enforced = { policy().lease.enforced },
            status = { coordinator.status },
            dispatch = { event -> coordinator.dispatch(event, AuditActor.SYSTEM) },
            onWarning = { expiresAt -> leaseListeners.forEach { it(expiresAt) } },
            scheduleCheck = { delay -> LeaseAlarm.schedule(this, delay) },
            audit = { type, detail, result -> auditLog.log(type, AuditActor.SYSTEM, detail, result) },
        )
    }

    private fun renewLicense(signed: String) {
        when (val outcome = licenses.accept(signed)) {
            is LicenseManager.Outcome.Accepted -> leaseGuard.check()
            // "no_renueva" es lo normal si el servidor reenvía la misma; el resto sí se deja a la vista.
            is LicenseManager.Outcome.Rejected ->
                if (outcome.reason != "no_renueva") {
                    auditLog.log(AuditType.LEASE, AuditActor.REMOTE, "licencia descartada: ${outcome.reason}", AuditResult.REJECTED)
                }
        }
    }

    private val commandRunner: CommandRunner by lazy {
        val dpm = getSystemService(DevicePolicyManager::class.java)
        CommandRunner(
            seen = PrefsSeenCommands(this),
            serverKeys = ::serverKeys,
            deviceId = { identity.identity?.deviceId },
            now = { identity.serverNow() },
            dispatch = { event -> coordinator.dispatch(event) },
            status = { coordinator.status },
            homePackage = { policy().kiosk.homePackage },
            unsyncedCount = { appReport.unsyncedCount },
            appBusy = { appReport.busy },
            actions = AndroidCommandActions(dpm, AgentAdminReceiver.component(this), ::checkUpdatesNow, ::diagnostics),
            audit = { type, detail, result -> auditLog.log(type, AuditActor.REMOTE, detail, result) },
        )
    }

    /** Ejecuta los comandos del latido y devuelve cada confirmación; lo irreversible va después de confirmar. */
    private fun runCommands(documents: List<String>) {
        val apiUrl = identity.identity?.apiUrl ?: return
        commandRunner.handle(documents).forEach { handled ->
            try {
                api(apiUrl).ack(identity.token().value, handled.id, handled.ack)
            } catch (_: IOException) {
                // El servidor lo reenvía y el agente repite la confirmación sin volver a ejecutarlo.
            }
            handled.afterAck?.invoke()
        }
    }

    // Solo se informa el espacio libre; no se va a reservar.
    @SuppressLint("UsableSpace")
    private fun diagnostics() =
        "modo=${coordinator.status.mode} agente=${BuildConfig.VERSION_NAME} politica=${policy().version} " +
            "bateria=${DeviceTelemetry.batteryPct(this)} libre=${filesDir.usableSpace} sinSincronizar=${appReport.unsyncedCount}"

    // Solo se informa el espacio libre; no se va a reservar.
    @SuppressLint("UsableSpace")
    private fun telemetry() =
        HeartbeatRequest(
            state = coordinator.status.mode.name,
            agentVersion = BuildConfig.VERSION_NAME,
            appVersion = DeviceTelemetry.appVersion(this, policy().kiosk.homePackage),
            policyVersion = policy().version,
            batteryPct = DeviceTelemetry.batteryPct(this),
            freeStorageBytes = filesDir.usableSpace,
            wifiRssi = DeviceTelemetry.wifiRssi(this),
            unsyncedCount = appReport.unsyncedCount,
            lastSyncAt = appReport.lastSyncAt,
        )

    private fun isLocal(apiUrl: String) = endpoints.isLocal(apiUrl)

    /** Pide enrolar (QR o adb); se completa en segundo plano, con reintentos. */
    fun requestEnrollment(request: PendingEnrollment) {
        if (identity.enrolled) return
        identityStore.pending = request
        AgentWork.enroll(this, isLocal(request.apiUrl))
    }

    /** Enrola lo pendiente, entra al kiosco y empieza a latir. */
    fun completeEnrollment() {
        val request = identityStore.pending ?: return
        if (!identity.enrolled) identity.enroll(request)
        coordinator.start()
        startHeartbeat()
    }

    fun heartbeatNow() {
        identity.identity?.let { AgentWork.heartbeatNow(this, isLocal(it.apiUrl)) }
    }

    private fun startHeartbeat() {
        scheduleHeartbeat()
        heartbeatNow()
    }

    /** También al cambiar la política, por si trae otro intervalo. */
    private fun scheduleHeartbeat() {
        val current = identity.identity ?: return
        AgentWork.scheduleHeartbeat(this, policy().heartbeat.intervalMinutes, isLocal(current.apiUrl))
    }

    /** Quienes quieren enterarse de los cambios de estado (el servicio AIDL). */
    val statusListeners = CopyOnWriteArraySet<(AgentStatus) -> Unit>()

    val unlockVerifier: UnlockVerifier by lazy {
        UnlockVerifier(
            store = PrefsUnlockStore(this),
            deviceId = { deviceId },
            publicKeys = ::serverKeys,
            mac = { if (identity.enrolled) deviceCrypto.unlockMac() else null },
            maxMinutes = { policy().maintenance.maxMinutes },
            audit = { detail, result -> auditLog.log(AuditType.UNLOCK_ATTEMPT, AuditActor.LOCAL, detail, result) },
            serverClock = { identity.serverNow() },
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
            canEnterKiosk = { identity.enrolled },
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
        appScope.launch { updates.reconcile() }
        coordinator.start()
        leaseGuard.check()
        resumeNetworkWork()
    }

    /** Al arrancar el proceso y cada vez que vuelve la red (§9.4). */
    fun resumeNetworkWork() {
        if (!getSystemService(UserManager::class.java).isUserUnlocked) return
        identityStore.pending?.let { AgentWork.enroll(this, isLocal(it.apiUrl)) }
        startHeartbeat()
        if (!watchingNetwork) {
            watchingNetwork = true
            getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) = heartbeatNow()
                },
            )
        }
    }

    private var watchingNetwork = false
}

val Context.agentApp: ArgosAgentApp
    get() = applicationContext as ArgosAgentApp
