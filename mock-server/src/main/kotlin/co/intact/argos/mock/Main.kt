package co.intact.argos.mock

import co.intact.argos.protocol.DevKeys
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.routing.RoutingContext
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.routing
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

fun main() {
    val port = System.getenv("PORT")?.toIntOrNull() ?: 8080
    // Solo en la máquina local: el mock emite desbloqueos sin autenticación.
    embeddedServer(Netty, port = port, host = "127.0.0.1", module = { module() }).start(wait = true)
}

/** Rutas del contrato §10 con la fase que las implementa. */
fun Application.module(devKeys: () -> DevKeys? = { DevKeys.load() }) {
    routing {
        get("/health") { call.respondText("""{"status":"ok"}""", ContentType.Application.Json) }

        post("/agent/v1/enroll") { notImplemented("F3") }
        post("/agent/v1/auth/challenge") { notImplemented("F3") }
        post("/agent/v1/auth/token") { notImplemented("F3") }
        post("/agent/v1/heartbeat") { notImplemented("F3") }
        get("/agent/v1/policy") { notImplemented("F4") }
        post("/agent/v1/commands/{id}/ack") { notImplemented("F4") }
        get("/agent/v1/releases") { notImplemented("F5") }
        post("/agent/v1/events") { notImplemented("F3") }

        post("/admin/v1/enrollment-tokens") { notImplemented("F3") }
        post("/admin/v1/devices/{id}/commands") { notImplemented("F4") }
        post("/admin/v1/devices/{id}/unlock-token") { unlockToken(devKeys()) }
        put("/admin/v1/tenants/{id}/policy") { notImplemented("F4") }
    }
}

@Serializable
private data class UnlockRequest(
    val challenge: String,
    val durationMinutes: Int = 30,
)

@Serializable
private data class UnlockResponse(
    val token: String,
    /** Solo para las duraciones que admite el código numérico (§6.3). */
    val code: String? = null,
)

/** §6.2/§6.3 con las llaves de desarrollo de `argos-cli dev init`. */
private suspend fun RoutingContext.unlockToken(keys: DevKeys?) {
    if (keys == null) {
        return error(HttpStatusCode.ServiceUnavailable, "sin_llaves_de_desarrollo")
    }
    val deviceId = call.parameters["id"].orEmpty()
    val request =
        try {
            Json.decodeFromString(UnlockRequest.serializer(), call.receiveText())
        } catch (_: SerializationException) {
            return error(HttpStatusCode.BadRequest, "peticion_invalida")
        }
    val grant =
        keys.grant(deviceId, request.challenge, request.durationMinutes, System.currentTimeMillis() / 1000)
            ?: return error(HttpStatusCode.BadRequest, "reto_o_duracion_invalidos")
    call.respondText(
        Json.encodeToString(UnlockResponse.serializer(), UnlockResponse(grant.token, grant.code)),
        ContentType.Application.Json,
    )
}

private suspend fun RoutingContext.error(
    status: HttpStatusCode,
    code: String,
) {
    call.respondText("""{"error":"$code"}""", ContentType.Application.Json, status)
}

private suspend fun RoutingContext.notImplemented(phase: String) {
    call.respondText(
        """{"error":"not_implemented","phase":"$phase"}""",
        ContentType.Application.Json,
        HttpStatusCode.NotImplemented,
    )
}
