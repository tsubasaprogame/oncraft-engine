package org.oncraft.net

import org.junit.jupiter.api.Test
import org.oncraft.core.errors.Result
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

class NetAuthTest {

    @Test
    fun `token length and control characters are bounded`() {
        assertEquals(
            NetErrorCode.INVALID_FIELD,
            failureCode(NetAuth.validateToken("a".repeat(NetAuth.MAX_TOKEN_LENGTH + 1))),
        )
        assertEquals(
            NetErrorCode.INVALID_FIELD,
            failureCode(NetAuth.validateToken("token\u0000value")),
        )
        assertTrue(NetAuth.validateToken("a".repeat(NetAuth.MAX_TOKEN_LENGTH)).isSuccess())
        assertTrue(NetAuth.validateToken(null).isSuccess())
        assertEquals(NetErrorCode.INVALID_FIELD, failureCode(NetAuth.validateRequiredToken(null)))
        assertEquals(NetErrorCode.INVALID_FIELD, failureCode(NetAuth.validateRequiredToken("  ")))
    }

    @Test
    fun `matches is exact and missing tokens never match`() {
        assertTrue(NetAuth.matches("secret", "secret"))
        assertFalse(NetAuth.matches("secret", "secreT"))
        assertFalse(NetAuth.matches("secret", "secret "))
        assertFalse(NetAuth.matches("secret", null))
        assertFalse(NetAuth.matches("secret", ""))
    }

    @Test
    fun `client hello auth token is additive and round-trips`() {
        val withoutToken = envelope(ClientHello(protocolVersion = 1, playerName = "Pilot"))
        val withToken = envelope(
            ClientHello(protocolVersion = 1, playerName = "Pilot", authToken = "token value"),
        )

        val plainJson = NetJson.encode(withoutToken).getOrThrow()
        assertFalse(plainJson.contains("authToken"), "unauthenticated hello must stay byte-compatible")
        assertEquals(withoutToken, NetJson.decode(plainJson).getOrThrow())

        val tokenJson = NetJson.encode(withToken).getOrThrow()
        assertTrue(tokenJson.contains("\"authToken\":\"token value\""))
        assertEquals(withToken, NetJson.decode(tokenJson).getOrThrow())
    }

    private fun envelope(payload: NetPayload): NetEnvelope = NetEnvelope(
        schemaVersion = NetProtocol.CURRENT_VERSION,
        type = payload.type,
        sessionId = "",
        playerId = "player-1",
        sequence = 0,
        tick = 0,
        payload = payload,
    )

    private fun failureCode(result: Result<*>): NetErrorCode {
        val failure = result as? Result.Failure ?: fail("Expected a failure, got $result")
        return (failure.error as NetProtocolException).code
    }
}
