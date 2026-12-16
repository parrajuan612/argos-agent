package co.intact.argos.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DeviceJwtTest {
    private val keys = Ed25519.generate()
    private val claims = DeviceJwt.Claims("dev-1", "t_1", iat = 1_000, exp = 1_900)

    @Test
    fun seVerificaMientrasNoVenza() {
        val token = DeviceJwt.issue(keys.privateKey, claims)
        assertEquals(claims, DeviceJwt.verify(keys.publicKey, token, 1_500))
        assertNull(DeviceJwt.verify(keys.publicKey, token, 1_900))
    }

    @Test
    fun otraLlaveOTokenAlteradoSeRechaza() {
        val token = DeviceJwt.issue(keys.privateKey, claims)
        assertNull(DeviceJwt.verify(Ed25519.generate().publicKey, token, 1_500))
        assertNull(DeviceJwt.verify(keys.publicKey, token.replaceFirst('.', 'x'), 1_500))
    }
}
