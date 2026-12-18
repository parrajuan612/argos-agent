package co.intact.argos.cli

import co.intact.argos.protocol.ApiJson
import com.github.ajalt.clikt.core.CliktCommand
import com.github.ajalt.clikt.core.CliktError
import com.github.ajalt.clikt.parameters.options.default
import com.github.ajalt.clikt.parameters.options.option
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod
import io.ktor.http.isSuccess
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.KSerializer
import java.io.IOException

internal fun CliktCommand.serverOption() =
    option("--server", help = "URL del servidor").default("http://localhost:8080")

/** POST a una ruta de administración; los errores salen como mensaje de la CLI. */
internal fun <Q, R> adminPost(
    server: String,
    path: String,
    requestSerializer: KSerializer<Q>,
    request: Q,
    responseSerializer: KSerializer<R>,
): R = adminSend(HttpMethod.Post, server, path, ApiJson.encodeToString(requestSerializer, request), responseSerializer)

internal fun <R> adminSend(
    method: HttpMethod,
    server: String,
    path: String,
    body: String,
    responseSerializer: KSerializer<R>,
): R = adminSendBody(method, server, path, body, responseSerializer)

internal fun <R> adminSendBytes(
    method: HttpMethod,
    server: String,
    path: String,
    body: ByteArray,
    responseSerializer: KSerializer<R>,
): R = adminSendBody(method, server, path, body, responseSerializer)

private fun <R> adminSendBody(
    method: HttpMethod,
    server: String,
    path: String,
    body: Any,
    responseSerializer: KSerializer<R>,
): R =
    runBlocking {
        try {
            HttpClient(CIO).use { client ->
                val response =
                    client.request(server.trimEnd('/') + path) {
                        this.method = method
                        setBody(body)
                    }
                val text = response.bodyAsText()
                if (!response.status.isSuccess()) throw CliktError("El servidor respondió ${response.status}: $text")
                ApiJson.decodeFromString(responseSerializer, text)
            }
        } catch (e: IOException) {
            throw CliktError("No se pudo hablar con $server: ${e.message}. ¿Está corriendo el mock-server?")
        }
    }
