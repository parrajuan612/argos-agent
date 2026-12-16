package co.intact.argos.protocol

import co.intact.argos.protocol.Policy.Companion.toJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ChallengeAndPolicyTest {
    @Test
    fun nonceUsaAlfabetoSinAmbiguos() {
        repeat(200) {
            val nonce = Challenge.newNonce()
            assertTrue(Challenge.isValidNonce(nonce), nonce)
            assertFalse(nonce.any { it in "01ILO" }, nonce)
        }
    }

    @Test
    fun retoMuestraIdCortoYNonce() {
        assertEquals("3C4D-K7Q2MX", Challenge.display("dev-1a2b3c4d", "K7Q2MX"))
    }

    @Test
    fun politicaDelSddSeParsea() {
        val text =
            """
            {"version":12,"tenantId":"t_cafe_wm",
             "kiosk":{"homePackage":"com.vault.argos","allowedPackages":["com.vault.argos","co.intact.argos.agent"],
                      "lockTaskFeatures":["GLOBAL_ACTIONS"],"statusBarDisabled":true},
             "restrictions":{"disallowFactoryReset":true,"autoTimeRequired":true},
             "appConfig":{"com.vault.argos":{"serverUrl":"https://api.intact.co","defaultPowerDbm":26}},
             "maintenance":{"maxMinutes":30},"lease":{"enforced":true,"days":7},
             "deviceTimezone":"America/Bogota","campoFuturo":1}
            """.trimIndent()
        val policy = Policy.parse(text)
        assertEquals(12, policy.version)
        assertEquals("com.vault.argos", policy.kiosk.homePackage)
        assertEquals(30, policy.maintenance.maxMinutes)
        assertEquals("America/Bogota", policy.deviceTimezone)
        assertEquals("+57 313 4963159", policy.branding.supportPhone)
        assertEquals(policy, Policy.parse(policy.toJson()))
    }
}
