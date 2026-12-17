package co.intact.argos.agent.wifi

import android.content.Context
import android.net.wifi.WifiConfiguration
import android.net.wifi.WifiManager
import androidx.core.content.edit
import co.intact.argos.agent.audit.AuditResult
import co.intact.argos.agent.net.AgentApi
import co.intact.argos.protocol.Policy
import co.intact.argos.protocol.SignedDocument
import co.intact.argos.protocol.WifiSecrets
import java.io.IOException
import java.security.GeneralSecurityException

/** Deja una red configurada en el equipo. */
fun interface WifiConfigurator {
    /** [password] es null en redes abiertas. true si quedó guardada. */
    fun configure(
        ssid: String,
        security: String,
        password: String?,
    ): Boolean
}

/** Qué versión de política ya quedó con sus redes puestas. */
interface WifiStore {
    var appliedVersion: Long
}

class PrefsWifiStore(
    context: Context,
) : WifiStore {
    private val prefs =
        context.createDeviceProtectedStorageContext().getSharedPreferences("agent_wifi", Context.MODE_PRIVATE)

    override var appliedVersion: Long
        get() = prefs.getLong(KEY, 0)
        set(value) = prefs.edit(commit = true) { putLong(KEY, value) }

    private companion object {
        const val KEY = "applied_version"
    }
}

/**
 * Pone las redes Wi-Fi de la política (§9.1). Las contraseñas no viajan en la política: se piden aparte, firmadas y
 * cada una cifrada para este equipo, y se descifran con su llave del Keystore. Bloquea: fuera del hilo principal.
 */
class WifiSync(
    private val store: WifiStore,
    private val policy: () -> Policy,
    private val api: () -> AgentApi?,
    private val token: () -> String,
    private val serverKeys: () -> List<ByteArray>,
    private val deviceId: () -> String?,
    private val tenantId: () -> String?,
    private val decrypt: (String) -> ByteArray,
    private val configurator: WifiConfigurator,
    private val audit: (detail: String, result: String) -> Unit,
) {
    @Synchronized
    fun sync() {
        val current = policy()
        if (current.wifi.isEmpty() || current.version == 0L || current.version == store.appliedVersion) return
        val secrets = if (current.wifi.any { it.security != OPEN }) fetchSecrets() ?: return else emptyMap()
        var allDone = true
        current.wifi.forEach { network ->
            val password =
                if (network.security == OPEN) {
                    null
                } else {
                    secrets[network.passwordRef]?.let(::open)
                }
            if (network.security != OPEN && password == null) {
                allDone = false
                audit("Wi-Fi ${network.ssid}: falta la contraseña (${network.passwordRef})", AuditResult.FAILED)
            } else if (!configurator.configure(network.ssid, network.security, password)) {
                allDone = false
                audit("Wi-Fi ${network.ssid}: el sistema no la guardó", AuditResult.FAILED)
            }
        }
        // Solo se da por aplicada si quedaron todas; si no, el siguiente latido lo reintenta.
        if (allDone) store.appliedVersion = current.version
    }

    private fun fetchSecrets(): Map<String, String>? {
        val signed =
            try {
                api()?.wifiSecrets(token())?.secrets ?: return null
            } catch (_: IOException) {
                return null // sin red: se reintenta en el siguiente latido
            }
        val document = SignedDocument.verify(serverKeys(), SignedDocument.WIFI, WifiSecrets.serializer(), signed)
        return when {
            document == null -> reject("firma_invalida")
            document.deviceId != deviceId() -> reject("otro_equipo")
            document.tenantId != tenantId() -> reject("otro_cliente")
            else -> document.secrets
        }
    }

    private fun reject(reason: String): Map<String, String>? {
        audit("contraseñas Wi-Fi descartadas: $reason", AuditResult.REJECTED)
        return null
    }

    private fun open(encrypted: String): String? =
        try {
            val bytes = decrypt(encrypted)
            try {
                bytes.toString(Charsets.UTF_8)
            } finally {
                bytes.fill(0)
            }
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

    private companion object {
        const val OPEN = "OPEN"
    }
}

/**
 * El Device Owner puede dar de alta redes con WifiManager aunque la API esté en desuso para las apps normales.
 * No se lee la lista de redes guardadas (pide permiso de ubicación): se recuerda aquí el id de cada una.
 */
@Suppress("DEPRECATION")
class AndroidWifiConfigurator(
    private val context: Context,
    private val wifi: WifiManager,
) : WifiConfigurator {
    private val ids = context.createDeviceProtectedStorageContext().getSharedPreferences("agent_wifi_ids", Context.MODE_PRIVATE)

    override fun configure(
        ssid: String,
        security: String,
        password: String?,
    ): Boolean {
        val config =
            WifiConfiguration().apply {
                SSID = "\"$ssid\""
                if (security == "OPEN") {
                    allowedKeyManagement.set(WifiConfiguration.KeyMgmt.NONE)
                } else {
                    preSharedKey = "\"$password\""
                    allowedKeyManagement.set(WifiConfiguration.KeyMgmt.WPA_PSK)
                }
            }
        // Si ya la dimos de alta (política anterior) se actualiza en lugar de duplicarla.
        val known = ids.getInt(ssid, -1)
        var id = -1
        if (known >= 0) {
            config.networkId = known
            id = wifi.updateNetwork(config)
        }
        if (id < 0) id = wifi.addNetwork(config)
        if (id < 0) return false
        ids.edit { putInt(ssid, id) }
        wifi.enableNetwork(id, false)
        wifi.saveConfiguration()
        return true
    }
}
