package co.intact.argos.agent

import android.app.Application
import android.content.Context
import co.intact.argos.agent.audit.AuditDatabase
import co.intact.argos.agent.audit.AuditLog
import co.intact.argos.agent.security.AndroidPackageSignatureSource
import co.intact.argos.agent.security.CallerVerifier
import co.intact.argos.agent.security.StaticTrustedCallers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Composición del agente: dependencias de vida igual a la del proceso. */
class ArgosAgentApp : Application() {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val auditLog: AuditLog by lazy {
        AuditLog(AuditDatabase.create(this).auditDao(), appScope, mirrorToLogcat = BuildConfig.DEBUG)
    }

    val callerVerifier: CallerVerifier by lazy {
        CallerVerifier(AndroidPackageSignatureSource(packageManager), StaticTrustedCallers(BuildConfig.TRUSTED_CALLERS))
    }

    override fun onCreate() {
        super.onCreate()
        appScope.launch { auditLog.prune() }
    }
}

val Context.agentApp: ArgosAgentApp
    get() = applicationContext as ArgosAgentApp
