package co.intact.argos.cli

import co.intact.argos.protocol.EnrollmentTokenRequest
import co.intact.argos.protocol.EnrollmentTokenResponse
import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.CliktError
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.options.required
import com.github.ajalt.clikt.parameters.types.choice
import com.github.ajalt.clikt.parameters.types.file
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.net.URI
import java.util.Base64

/** Red de la estación de preparación que el QR le deja a la pistola. */
data class ProvisioningWifi(
    val ssid: String,
    val password: String,
    /** WPA, WEP o NONE, como los pide Android. */
    val security: String,
)

private const val ADMIN_COMPONENT = "co.intact.argos.agent/.AgentAdminReceiver"
private const val EXTRA = "android.app.extra."
private const val SHA256_HEX = 64

/**
 * JSON del QR de aprovisionamiento de Android (§12): quién es el administrador, de dónde bajar el APK, con qué firma,
 * la red de la estación y los datos de enrolamiento. El agente lee `enrollmentToken` y `apiUrl` de los extras.
 */
fun provisioningPayload(
    apkUrl: String,
    signingCertSha256: String,
    enrollmentToken: String,
    tenantId: String,
    apiUrl: String,
    wifi: ProvisioningWifi? = null,
    allowCleartext: Boolean = false,
): JsonObject {
    requireUrl(apkUrl, "la URL del APK", allowCleartext)
    requireUrl(apiUrl, "apiUrl", allowCleartext)
    if (enrollmentToken.isBlank()) throw CliktError("Falta el token de enrolamiento.")
    return buildJsonObject {
        put(EXTRA + "PROVISIONING_DEVICE_ADMIN_COMPONENT_NAME", ADMIN_COMPONENT)
        put(EXTRA + "PROVISIONING_DEVICE_ADMIN_PACKAGE_DOWNLOAD_LOCATION", apkUrl)
        put(EXTRA + "PROVISIONING_DEVICE_ADMIN_SIGNATURE_CHECKSUM", signatureChecksum(signingCertSha256))
        // La pistola debe quedar con todas las apps del fabricante: el lector RFID y el escáner dependen de ellas.
        put(EXTRA + "PROVISIONING_LEAVE_ALL_SYSTEM_APPS_ENABLED", true)
        if (wifi != null) {
            put(EXTRA + "PROVISIONING_WIFI_SSID", wifi.ssid)
            put(EXTRA + "PROVISIONING_WIFI_SECURITY_TYPE", wifi.security)
            if (wifi.security != "NONE") put(EXTRA + "PROVISIONING_WIFI_PASSWORD", wifi.password)
        }
        put(
            EXTRA + "PROVISIONING_ADMIN_EXTRAS_BUNDLE",
            buildJsonObject {
                put("enrollmentToken", enrollmentToken)
                put("tenantId", tenantId)
                put("apiUrl", apiUrl)
            },
        )
    }
}

/** SHA-256 del certificado (hex, con o sin `:`) en el formato de Android: base64 seguro para URL, sin relleno. */
fun signatureChecksum(certSha256: String): String {
    val hex = certSha256.replace(":", "").trim()
    if (hex.length != SHA256_HEX || !hex.all { it in "0123456789abcdefABCDEF" }) {
        throw CliktError(
            "El SHA-256 del certificado debe tener 64 dígitos hexadecimales (apksigner verify --print-certs).",
        )
    }
    val bytes = ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
}

private fun requireUrl(
    url: String,
    what: String,
    allowCleartext: Boolean,
) {
    val parsed = runCatching { URI(url) }.getOrNull()
    val scheme = parsed?.scheme
    val ok = parsed?.host != null && (scheme == "https" || (allowCleartext && scheme == "http"))
    if (!ok) {
        throw CliktError(
            "$what debe ser una URL https${if (allowCleartext) " (o http con --allow-http)" else ""}: $url",
        )
    }
}

fun provisioningQr(): CliktCommand = ProvisioningQr()

private class ProvisioningQr : CliktCommand(name = "provisioning-qr") {
    private val server by serverOption()
    private val tenant by option("--tenant", help = "Cliente al que queda ligada la pistola").required()
    private val apiUrl by option("--api-url", help = "URL del servidor a la que se enrola la pistola").required()
    private val apkUrl by option("--apk-url", help = "URL https de descarga del APK del agente").required()
    private val cert by option(
        "--cert-sha256",
        help = "SHA-256 del certificado del APK (apksigner verify --print-certs)",
    ).required()
    private val token by option("--token", help = "Token de enrolamiento ya creado; si no, se pide uno al servidor")
    private val wifiSsid by option("--wifi-ssid", help = "Red de la estación de preparación")
    private val wifiPassword by option("--wifi-password", help = "Clave de esa red").default("")
    private val wifiSecurity by option(
        "--wifi-security",
        help = "Seguridad de esa red",
    ).choice("WPA", "WEP", "NONE").default("WPA")
    private val allowHttp by option("--allow-http", help = "Solo desarrollo: acepta http (mock local)").flag()
    private val jsonOnly by option("--json-only", help = "Imprime el JSON y no genera el PNG").flag()
    private val out by option("--out", help = "Archivo PNG del QR").file().default(File("provisioning-qr.png"))

    override fun help(context: Context) =
        "QR para aprovisionar una pistola de fábrica (§12). Contiene un token de enrolamiento: es secreto, de un solo uso."

    override fun run() {
        val ssid = wifiSsid
        if (ssid == null && wifiPassword.isNotEmpty()) throw CliktError("Falta --wifi-ssid.")
        if (ssid != null && wifiSecurity != "NONE" && wifiPassword.isEmpty()) throw CliktError("Falta --wifi-password.")
        val enrollmentToken =
            token ?: adminPost(
                server,
                "/admin/v1/enrollment-tokens",
                EnrollmentTokenRequest.serializer(),
                EnrollmentTokenRequest(tenant),
                EnrollmentTokenResponse.serializer(),
            ).enrollmentToken
        val payload =
            provisioningPayload(
                apkUrl = apkUrl,
                signingCertSha256 = cert,
                enrollmentToken = enrollmentToken,
                tenantId = tenant,
                apiUrl = apiUrl,
                wifi = ssid?.let { ProvisioningWifi(it, wifiPassword, wifiSecurity) },
                allowCleartext = allowHttp,
            )
        val text = payload.toString()
        if (jsonOnly) {
            echo(text)
            return
        }
        writeQr(text, out, size = PROVISIONING_QR_SIZE, lowRedundancy = true)
        echo(
            "QR guardado en ${out.absolutePath}. En la bienvenida de la pistola restablecida, toca 6 veces y escanéalo.",
        )
        echo("Es de un solo uso y lleva el token de enrolamiento: no lo compartas ni lo guardes.")
    }
}

private const val PROVISIONING_QR_SIZE = 900
