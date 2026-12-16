package co.intact.argos.mock

import co.intact.argos.protocol.DevKeys
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MockServerTest {
    @Test
    fun healthResponde() =
        testApplication {
            application { module() }
            val response = client.get("/health")
            assertEquals(HttpStatusCode.OK, response.status)
            assertTrue("ok" in response.bodyAsText())
        }

    @Test
    fun rutasDelContratoExistenComoNoImplementadas() =
        testApplication {
            application { module() }
            val response = client.post("/agent/v1/enroll")
            assertEquals(HttpStatusCode.NotImplemented, response.status)
            assertTrue("F3" in response.bodyAsText())
        }

    @Test
    fun emiteTokenDeDesbloqueoParaElReto() =
        testApplication {
            val keys = DevKeys.generate()
            application { module { keys } }
            val response =
                client.post("/admin/v1/devices/dev-1a2b3c4d/unlock-token") {
                    setBody("""{"challenge":"3C4D-K7Q2MX","durationMinutes":30}""")
                }
            assertEquals(HttpStatusCode.OK, response.status)
            assertTrue("ARGOS1." in response.bodyAsText())
        }

    @Test
    fun rechazaUnRetoDeOtroEquipo() =
        testApplication {
            application { module { DevKeys.generate() } }
            val response =
                client.post("/admin/v1/devices/dev-1a2b3c4d/unlock-token") {
                    setBody("""{"challenge":"FFFF-K7Q2MX"}""")
                }
            assertEquals(HttpStatusCode.BadRequest, response.status)
        }
}
