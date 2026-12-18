package co.intact.argos.cli

import co.intact.argos.protocol.ApiJson
import co.intact.argos.protocol.CommandRequest
import co.intact.argos.protocol.CommandResponse
import co.intact.argos.protocol.CommandType
import co.intact.argos.protocol.PublishPolicyResponse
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
import io.ktor.http.HttpMethod

fun command(): CliktCommand = Group("command", "Comandos remotos (§9.2).").subcommands(CommandSend())

fun policyGroup(): CliktCommand = Group("policy", "Política administrada (§9.1).").subcommands(PolicyPublish())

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
