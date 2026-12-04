package co.intact.argos.agent.policy

import co.intact.argos.agent.BuildConfig
import co.intact.argos.protocol.Policy

/**
 * Política local mientras no exista la política firmada del servidor (F4).
 * `homePackage`: com.vault.argos (release) / com.vault.argos.demo (debug), SDD §15.
 * Los paquetes del fabricante se agregan a medida que se descubren en la pistola (§14).
 */
object DevPolicy {
    const val AGENT_PACKAGE = "co.intact.argos.agent"

    /** Paquetes del fabricante que deben seguir funcionando en el kiosco (lector, teclas). Se completan en F2. */
    val VENDOR_PACKAGES: List<String> = emptyList()

    fun current(): Policy {
        val extra = BuildConfig.DEV_EXTRA_PACKAGES.split(',').map(String::trim).filter(String::isNotEmpty)
        return Policy(
            version = 0,
            kiosk =
                Policy.Kiosk(
                    homePackage = BuildConfig.HOME_PACKAGE,
                    allowedPackages = (listOf(BuildConfig.HOME_PACKAGE, AGENT_PACKAGE) + VENDOR_PACKAGES + extra).distinct(),
                ),
        )
    }
}
