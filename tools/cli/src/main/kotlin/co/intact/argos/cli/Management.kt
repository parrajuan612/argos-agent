package co.intact.argos.cli

import co.intact.argos.protocol.ApiJson
import co.intact.argos.protocol.CommandRequest
import co.intact.argos.protocol.CommandResponse
import co.intact.argos.protocol.CommandType
import co.intact.argos.protocol.PublishPolicyResponse
import co.intact.argos.protocol.PublishReleaseResponse
import co.intact.argos.protocol.PutWifiSecretRequest
import co.intact.argos.protocol.PutWifiSecretResponse
import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.subcommands
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.flag
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.options.required
import com.github.ajalt.clikt.parameters.types.enum
import com.github.ajalt.clikt.parameters.types.file
import com.github.ajalt.clikt.parameters.types.int
import com.github.ajalt.clikt.parameters.types.long
import io.ktor.http.HttpMethod
import java.net.URLEncoder

fun command(): CliktCommand = Group("command", "Comandos remotos (§9.2).").subcommands(CommandSend())

fun policyGroup(): CliktCommand = Group("policy", "Política administrada (§9.1).").subcommands(PolicyPublish())

fun releaseGroup(): CliktCommand =
    Group("release", "Versiones para la actualización remota (§9.3).").subcommands(ReleasePublish())

fun wifiGroup(): CliktCommand = Group("wifi", "Contraseñas Wi-Fi de la política.").subcommands(WifiSetSecret())

private class CommandSend : CliktCommand(name = "send") {
    private val server by serverOption()
    private val device by option("--device", help = "ID del equipo (dev-xxxxxxxx)").required()
    private val type by option("--type", help = "Comando").enum<CommandType>(ignoreCase = true).required()
    private val minutes by option("--minutes", help = "Duración (START_MAINTENANCE)").int()
    private val message by option("--message", help = "Texto que ve el usuario (LOCK)").default("")
    private val force by option("--force", help = "Aunque haya datos sin sincronizar").flag()
    private val confirm by option("--confirm", help = "WIPE: repite el ID del equipo").default("")

    override fun help(context: Context) = "Encola un comando; la pistola lo recibe en su siguiente latido."

    override fun run() {
        val response =
            adminPost(
                server,
                "/admin/v1/devices/$device/commands",
                CommandRequest.serializer(),
                CommandRequest(type, minutes, message, force, confirm),
                CommandResponse.serializer(),
            )
        echo(response.id)
    }
}

private class PolicyPublish : CliktCommand(name = "publish") {
    private val server by serverOption()
    private val tenant by option("--tenant", help = "Cliente").required()
    private val file by option("--file", help = "Política en JSON (§9.1)").file(mustExist = true).required()

    override fun help(context: Context) = "Publica la política de un cliente; el servidor pone la versión y la firma."

    override fun run() {
        val response =
            adminSend(
                HttpMethod.Put,
                server,
                "/admin/v1/tenants/$tenant/policy",
                file.readText(),
                PublishPolicyResponse.serializer(),
            )
        echo("Política publicada: versión ${response.version}")
    }
}

private class WifiSetSecret : CliktCommand(name = "set-secret") {
    private val server by serverOption()
    private val tenant by option("--tenant", help = "Cliente").required()
    private val ref by option("--ref", help = "passwordRef de la política").required()
    private val password by option(
        "--password",
        help = "Contraseña (solo desarrollo: queda en el historial)",
    ).required()

    override fun help(context: Context) = "Guarda la contraseña de una red; cada equipo la recibe cifrada para él."

    override fun run() {
        val response =
            adminSend(
                HttpMethod.Put,
                server,
                "/admin/v1/tenants/$tenant/wifi-secrets/$ref",
                ApiJson.encodeToString(PutWifiSecretRequest.serializer(), PutWifiSecretRequest(password)),
                PutWifiSecretResponse.serializer(),
            )
        echo("Guardada: ${response.ref}")
    }
}

private class ReleasePublish : CliktCommand(name = "publish") {
    private val server by serverOption()
    private val channel by option("--channel", help = "canary o stable").default("canary")
    private val apk by option("--apk", help = "APK a publicar").file(mustExist = true).required()
    private val packageName by option("--package", help = "Paquete del APK").required()
    private val versionCode by option("--version-code", help = "versionCode del APK").long().required()
    private val versionName by option("--version-name", help = "versionName del APK").default("")
    private val cert by option(
        "--cert-sha256",
        help = "SHA-256 del certificado de firma (apksigner --print-certs)",
    ).required()
    private val minAgent by option("--min-agent-version", help = "versionCode mínimo del agente").long().default(0)
    private val rollout by option("--rollout", help = "% de equipos que la reciben").int().default(100)

    override fun help(context: Context) = "Publica un APK: el servidor calcula su hash y firma el manifiesto."

    override fun run() {
        val query =
            listOf(
                "package" to packageName,
                "versionCode" to versionCode.toString(),
                "versionName" to versionName,
                "certSha256" to cert.replace(":", ""),
                "minAgentVersion" to minAgent.toString(),
                "rollout" to rollout.toString(),
            ).joinToString("&") { (k, v) -> "$k=" + URLEncoder.encode(v, Charsets.UTF_8) }
        val response =
            adminSendBytes(
                HttpMethod.Put,
                server,
                "/admin/v1/releases/$channel?$query",
                apk.readBytes(),
                PublishReleaseResponse.serializer(),
            )
        echo("Publicada en $channel: versionCode ${response.versionCode}, sha256 ${response.sha256}")
    }
}
