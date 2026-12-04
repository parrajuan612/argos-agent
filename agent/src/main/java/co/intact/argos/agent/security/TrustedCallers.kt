package co.intact.argos.agent.security

/** Paquetes autorizados a usar el AIDL y el SHA-256 de sus certificados (`trustedCallers`, SDD §9.1). */
fun interface TrustedCallersProvider {
    fun trustedCertsFor(packageName: String): Set<String>
}

/**
 * F1: lista fija compilada en BuildConfig.TRUSTED_CALLERS. En F4 se reemplaza por la política firmada.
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

/** Hex en mayúsculas sin separadores. */
fun normalizeSha256(hash: String): String = hash.replace(":", "").trim().uppercase()
