package co.intact.argos.mock

import io.ktor.client.request.get
import io.ktor.client.request.post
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
}
