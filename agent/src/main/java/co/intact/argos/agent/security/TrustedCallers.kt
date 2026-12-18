package co.intact.argos.agent.security

/** Paquetes autorizados a usar el AIDL y el SHA-256 de sus certificados (`trustedCallers`, SDD §9.1). */
fun interface TrustedCallersProvider {
    fun trustedCertsFor(packageName: String): Set<String>
}

/**
 * Lista fija compilada en BuildConfig.TRUSTED_CALLERS: rige hasta que la política firmada traiga la suya.
 * Formato: `paquete=SHA256|SHA256;paquete2=SHA256`. Acepta hashes con ":" (formato keytool).
 */
class StaticTrustedCallers(
    spec: String,
) : TrustedCallersProvider {
    private val byPackage: Map<String, Set<String>> = parse(spec)

    override fun trustedCertsFor(packageName: String): Set<String> = byPackage[packageName].orEmpty()

    companion object {
        fun parse(spec: String): Map<String, Set<String>> =
            spec
                .split(';')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .associate { entry ->
                    val pkg = entry.substringBefore('=').trim()
                    require(pkg.isNotEmpty() && entry.contains('=')) { "Entrada inválida en trustedCallers: $entry" }
                    val certs =
                        entry
                            .substringAfter('=')
                            .split('|')
                            .map(::normalizeSha256)
                            .filter { it.isNotEmpty() }
                            .toSet()
                    pkg to certs
                }
    }
}

/**
 * Autoriza según la política firmada del servidor (§9.1 `trustedCallers`); mientras no traiga ninguno,
 * rige la lista compilada ([fallback]).
 */
class PolicyTrustedCallers(
    private val fromPolicy: () -> Map<String, List<String>>,
    private val fallback: TrustedCallersProvider,
) : TrustedCallersProvider {
    override fun trustedCertsFor(packageName: String): Set<String> {
        val policy = fromPolicy()
        if (policy.isEmpty()) return fallback.trustedCertsFor(packageName)
        return policy[packageName].orEmpty().map(::normalizeSha256).filter { it.isNotEmpty() }.toSet()
    }
}

/** Hex en mayúsculas sin separadores. */
fun normalizeSha256(hash: String): String = hash.replace(":", "").trim().uppercase()
