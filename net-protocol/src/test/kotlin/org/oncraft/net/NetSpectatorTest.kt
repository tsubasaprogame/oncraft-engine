package org.oncraft.net

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * A5 wire tests: the spectator claim is an opt-in reduction of a connection's power.
 *
 * The claim is additive, so a hello without it stays byte-identical; the server keeps the
 * connection for snapshots and refuses input elsewhere (see `SpectatorHostTest`).
 */
class NetSpectatorTest {

    @Test
    fun `spectator hello carries the claim and the server observes it`() {
        val pair = LoopbackSession.pair("viewer-1", clientSpectator = true)
        try {
            pair.client.connect().getOrThrow()
            val hello = pair.client.peekOutbound() ?: fail("client did not queue a hello")
            val json = NetJson.encode(hello).getOrThrow()
            assertTrue(json.contains("\"spectator\":true"), json)

            pair.client.deliver()
            val event = pair.server.receive().getOrThrow()
            assertIs<NetEvent.Connected>(event)
            assertTrue(pair.server.session.peerSpectator)
        } finally {
            pair.client.close()
            pair.server.close()
        }
    }

    @Test
    fun `plain hello does not emit a spectator field`() {
        val pair = LoopbackSession.pair("player-1")
        try {
            pair.client.connect().getOrThrow()
            val hello = pair.client.peekOutbound() ?: fail("client did not queue a hello")
            val json = NetJson.encode(hello).getOrThrow()
            assertFalse(json.contains("spectator"), json)

            pair.client.deliver()
            pair.server.receive().getOrThrow()
            assertFalse(pair.server.session.peerSpectator)
        } finally {
            pair.client.close()
            pair.server.close()
        }
    }

    @Test
    fun `spectator field must be a boolean`() {
        val json = """
            {"schemaVersion":1,"type":"clientHello","sessionId":"","playerId":"viewer-1",
             "sequence":0,"tick":0,
             "payload":{"protocolVersion":1,"playerName":"viewer-1","spectator":"yes"}}
        """.trimIndent().replace("\n", "")
        val failure = NetJson.decode(json) as? org.oncraft.core.errors.Result.Failure
            ?: fail("a non-boolean spectator field must be rejected")
        val error = assertIs<NetProtocolException>(failure.error)
        assertEquals(NetErrorCode.INVALID_FIELD, error.code)
    }
}
