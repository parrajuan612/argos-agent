package co.intact.argos.agent.security

import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.os.Build
import java.security.MessageDigest

/** Lo que el verificador necesita del sistema; separado para probar la lógica en JVM. */
interface PackageSignatureSource {
    fun packagesForUid(uid: Int): List<String>

    /** SHA-256 de los certificados con que está firmado hoy el APK. Vacío si no se pueden leer. */
    fun signerSha256(packageName: String): List<String>
}

sealed interface CallerCheck {
    data class Allowed(
        val packageName: String,
    ) : CallerCheck

    data class Rejected(
        val uid: Int,
        val packages: List<String>,
        val signers: Map<String, List<String>>,
    ) : CallerCheck
}

/**
 * Verificación del llamador del AIDL (SDD §9.5): uid → paquetes → SHA-256 del certificado,
 * comparado con trustedCallers. No depende de que agente y app compartan llave, y funciona desde API 29.
 * Con varios firmantes, todos deben estar autorizados.
 */
class CallerVerifier(
    private val source: PackageSignatureSource,
    private val trusted: TrustedCallersProvider,
) {
    fun verify(uid: Int): CallerCheck {
        val packages = source.packagesForUid(uid)
        val seen = mutableMapOf<String, List<String>>()
        for (pkg in packages) {
            val allowed = trusted.trustedCertsFor(pkg)
            if (allowed.isEmpty()) continue
            val signers = source.signerSha256(pkg).map(::normalizeSha256)
            seen[pkg] = signers
            if (signers.isNotEmpty() && signers.all { it in allowed }) return CallerCheck.Allowed(pkg)
        }
        packages.filterNot(seen::containsKey).forEach { seen[it] = source.signerSha256(it).map(::normalizeSha256) }
        return CallerCheck.Rejected(uid, packages, seen)
    }
}

class AndroidPackageSignatureSource(
    private val pm: PackageManager,
) : PackageSignatureSource {
    override fun packagesForUid(uid: Int): List<String> = pm.getPackagesForUid(uid)?.toList().orEmpty()

    @SuppressLint("PackageManagerGetSignatures") // Se usa GET_SIGNING_CERTIFICATES (API 28+), no GET_SIGNATURES.
    override fun signerSha256(packageName: String): List<String> =
        try {
            val info =
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getPackageInfo(
                        packageName,
                        PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
                    )
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                }
            // apkContentsSigners: firmantes actuales del APK (sin certificados pasados de rotación).
            info.signingInfo?.apkContentsSigners.orEmpty().map { sha256Hex(it.toByteArray()) }
        } catch (_: PackageManager.NameNotFoundException) {
            emptyList()
        }
}

fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02X".format(it) }
