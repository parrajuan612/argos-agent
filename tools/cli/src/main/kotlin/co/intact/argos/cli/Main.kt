package co.intact.argos.cli

import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.Context
import com.github.ajalt.clikt.core.main
import com.github.ajalt.clikt.core.subcommands
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.option
import com.github.ajalt.clikt.parameters.options.versionOption
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.runBlocking

class ArgosCli : CliktCommand(name = "argos-cli") {
    init {
        versionOption("0.1.0")
    }

    override fun help(context: Context) = "Administración de pistolas Intact (mientras no exista consola web)."

    override fun run() = Unit
}

class Ping : CliktCommand() {
    private val server by option("--server", help = "URL del servidor").default("http://localhost:8080")

    override fun help(context: Context) = "Verifica que el servidor (o el mock-server) responda."

    override fun run() =
        runBlocking {
            HttpClient(CIO).use { client ->
                echo(client.get("${server.trimEnd('/')}/health").bodyAsText())
            }
        }
}

fun cli() = ArgosCli().subcommands(Ping(), dev(), unlock())

fun main(args: Array<String>) = cli().main(args)
