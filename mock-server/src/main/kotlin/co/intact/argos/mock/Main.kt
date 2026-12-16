package co.intact.argos.mock

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.engine.embeddedServer
import io.ktor.server.netty.Netty
import io.ktor.server.response.respondText
import io.ktor.server.routing.RoutingContext
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put
import io.ktor.server.routing.routing

fun main() {
    val port = System.getenv("PORT")?.toIntOrNull() ?: 8080
    embeddedServer(Netty, port = port, module = Application::module).start(wait = true)
}

/** Rutas del contrato §10 con la fase que las implementa. */
fun Application.module() {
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
        post("/admin/v1/devices/{id}/unlock-token") { notImplemented("F2") }
        put("/admin/v1/tenants/{id}/policy") { notImplemented("F4") }
    }
}

private suspend fun RoutingContext.notImplemented(phase: String) {
    call.respondText(
        """{"error":"not_implemented","phase":"$phase"}""",
        ContentType.Application.Json,
        HttpStatusCode.NotImplemented,
    )
}
