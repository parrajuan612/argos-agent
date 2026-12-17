package co.intact.argos.agent.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Lee paquete, versión y certificado del propio archivo, sin fiarse de lo que diga el servidor. */
class AndroidApkInspector(
    private val context: Context,
) : ApkInspector {
    @Suppress("DEPRECATION")
    override fun inspect(file: File): ApkInfo? {
        val info =
            context.packageManager.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNING_CERTIFICATES) ?: return null
        val signing = info.signingInfo
        val signers = signing?.apkContentsSigners.orEmpty()
        // Con varios firmantes o rotación de llaves no se acepta: el manifiesto fija un solo certificado.
        val cert =
            signers.singleOrNull()?.takeUnless { signing?.hasMultipleSigners() == true }?.let {
                MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).joinToString("") { b -> "%02X".format(b) }
            }
        return ApkInfo(info.packageName, info.longVersionCode, cert)
    }
}

/** Resultados de las sesiones de instalación, entregados por [InstallResultReceiver]. */
internal object InstallResults {
    private val pending = ConcurrentHashMap<Int, CompletableFuture<String?>>()

    fun expect(sessionId: Int): CompletableFuture<String?> = CompletableFuture<String?>().also { pending[sessionId] = it }

    fun deliver(
        sessionId: Int,
        problem: String?,
    ) {
        pending.remove(sessionId)?.complete(problem)
    }
}

/** Instala con PackageInstaller; siendo Device Owner no pide confirmación al usuario. */
class AndroidApkInstaller(
    private val context: Context,
) : ApkInstaller {
    override fun install(file: File): String? {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        // Antes de Android 12 el Device Owner ya instala sin pedir confirmación.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        val result = InstallResults.expect(id)
        installer.openSession(id).use { session ->
            file.inputStream().use { input ->
                session.openWrite("apk", 0, file.length()).use { out ->
                    input.copyTo(out)
                    session.fsync(out)
                }
            }
            val intent =
                PendingIntent.getBroadcast(
                    context,
                    id,
                    Intent(context, InstallResultReceiver::class.java).setAction(InstallResultReceiver.ACTION),
                    // Mutable: el sistema le agrega el estado y el mensaje.
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
                )
            session.commit(intent.intentSender)
        }
        return try {
            result.get(INSTALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        } catch (_: TimeoutException) {
            "tiempo_agotado"
        }
    }

    private companion object {
        const val INSTALL_TIMEOUT_SECONDS = 180L
    }
}

class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action != ACTION) return
        val id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val problem =
            when (status) {
                PackageInstaller.STATUS_SUCCESS -> null
                PackageInstaller.STATUS_PENDING_USER_ACTION -> "pide_confirmacion_del_usuario"
                else -> "estado_$status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()}".trim()
            }
        InstallResults.deliver(id, problem)
    }

    companion object {
        const val ACTION = "co.intact.argos.agent.action.INSTALL_RESULT"
    }
}
