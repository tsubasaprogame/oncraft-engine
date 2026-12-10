package org.oncraft.net

import org.junit.jupiter.api.Test
import org.oncraft.core.errors.Result
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.test.fail

class NetSessionTest {

    @Test
    fun `handshake establishes a session on both sides`() {
        val pair = LoopbackSession.pair("player-1", serverPlayerId = "host", seed = 7)

        val connected = handshake(pair)

        assertTrue(connected.sessionId.startsWith("session-"))
        assertEquals("session-1", connected.sessionId)
        assertEquals(7L, connected.seed)
        assertEquals(connected.sessionId, pair.client.sessionId)
        assertEquals(connected.sessionId, pair.server.sessionId)
        assertEquals(NetSessionState.CONNECTED, pair.client.state)
        assertEquals(NetSessionState.CONNECTED, pair.server.state)
    }

    @Test
    fun `client ready is accepted after the handshake`() {
        val pair = LoopbackSession.pair("player-1")
        handshake(pair)

        val ready = pair.client.sendReady().getOrThrow()
        assertEquals(1L, ready.sequence)
        assertEquals(NetPayloadType.CLIENT_READY, ready.type)
        assertEquals(1, pair.client.deliver())

        val event = assertIs<NetEvent.Ready>(pair.server.receive().getOrThrow()!!)
        assertEquals("player-1", event.playerId)
    }

    @Test
    fun `sending before the handshake is rejected`() {
        val pair = LoopbackSession.pair("player-1")

        assertEquals(NetErrorCode.HANDSHAKE_REQUIRED, failureCode(pair.client.sendReady()))
    }

    @Test
    fun `protocol version mismatch is rejected at the handshake`() {
        val pair = LoopbackSession.pair("player-1", clientProtocolVersion = 2)
        assertTrue(pair.server.connect().isSuccess())
        assertEquals(0L, pair.client.connect().getOrThrow()!!.sequence)
        assertEquals(1, pair.client.deliver())

        assertEquals(
            NetErrorCode.PROTOCOL_VERSION_MISMATCH,
            failureCode(pair.server.receive()),
        )
        assertEquals(NetSessionState.LISTENING, pair.server.state)
        assertEquals("", pair.server.sessionId)
    }

    @Test
    fun `duplicate input sequence is rejected`() {
        val pair = LoopbackSession.pair("player-1")
        handshake(pair)

        val frame = pair.client
            .sendInput(listOf(NetCommand("move", mapOf("dir" to "north"))))
            .getOrThrow()
        assertEquals(1, pair.client.deliver())

        val received = assertIs<NetEvent.InputReceived>(pair.server.receive().getOrThrow()!!)
        assertEquals("player-1", received.playerId)
        assertEquals(NetErrorCode.DUPLICATE_SEQUENCE, failureCode(pair.server.receive(frame)))
    }

    @Test
    fun `out-of-order input sequence is rejected`() {
        val pair = LoopbackSession.pair("player-1")
        handshake(pair)

        val gap = NetEnvelope(
            schemaVersion = NetProtocol.CURRENT_VERSION,
            type = NetPayloadType.INPUT_FRAME,
            sessionId = pair.client.sessionId,
            playerId = "player-1",
            sequence = 5,
            tick = pair.client.tick,
            payload = InputFrame(
                tick = pair.client.tick,
                sequence = 5,
                commands = emptyList(),
            ),
        )

        assertEquals(NetErrorCode.OUT_OF_ORDER_SEQUENCE, failureCode(pair.server.receive(gap)))
    }

    @Test
    fun `input from a different session is rejected`() {
        val pair = LoopbackSession.pair("player-1")
        handshake(pair)

        val forged = NetEnvelope(
            schemaVersion = NetProtocol.CURRENT_VERSION,
            type = NetPayloadType.INPUT_FRAME,
            sessionId = "session-999",
            playerId = "player-1",
            sequence = 1,
            tick = pair.client.tick,
            payload = InputFrame(
                tick = pair.client.tick,
                sequence = 1,
                commands = emptyList(),
            ),
        )

        assertEquals(NetErrorCode.SESSION_MISMATCH, failureCode(pair.server.receive(forged)))
    }

    @Test
    fun `valid snapshot is accepted and checksum mismatch is rejected`() {
        val pair = LoopbackSession.pair("player-1")
        handshake(pair)

        val checksum = NetChecksum.of("world-state")
        val snapshot = pair.server
            .send(Snapshot(tick = pair.server.tick, checksum = checksum, state = "world-state"))
            .getOrThrow()
        assertEquals(1, pair.server.deliver())

        val event = assertIs<NetEvent.SnapshotReceived>(pair.client.receive().getOrThrow()!!)
        assertEquals("world-state", event.snapshot.state)
        assertEquals(checksum, event.snapshot.checksum)
    }

    @Test
    fun `snapshot checksum mismatch is rejected without consuming the sequence`() {
        val pair = LoopbackSession.pair("player-1")
        handshake(pair)

        val bad = pair.server
            .send(Snapshot(tick = 0, checksum = "deadbeef", state = "world-state"))
            .getOrThrow()
        assertEquals(1, pair.server.deliver())

        assertEquals(NetErrorCode.CHECKSUM_MISMATCH, failureCode(pair.client.receive()))

        val corrected = bad.copy(
            payload = Snapshot(
                tick = 0,
                checksum = NetChecksum.of("world-state"),
                state = "world-state",
            ),
        )
        val event = assertIs<NetEvent.SnapshotReceived>(pair.client.receive(corrected).getOrThrow())
        assertEquals("world-state", event.snapshot.state)
    }

    @Test
    fun `server rejects a client-only snapshot direction`() {
        val pair = LoopbackSession.pair("player-1")
        handshake(pair)

        val snapshot = NetEnvelope(
            schemaVersion = NetProtocol.CURRENT_VERSION,
            type = NetPayloadType.SNAPSHOT,
            sessionId = pair.client.sessionId,
            playerId = "player-1",
            sequence = 1,
            tick = 0,
            payload = Snapshot(0, NetChecksum.of(null), null),
        )

        assertEquals(NetErrorCode.UNEXPECTED_MESSAGE, failureCode(pair.server.receive(snapshot)))
    }

    @Test
    fun `reconnect creates a fresh session and resets sequence state`() {
        val pair = LoopbackSession.pair("player-1", seed = 3)
        val firstSession = handshake(pair).sessionId

        repeat(2) {
            pair.client.sendInput(listOf(NetCommand("move"))).getOrThrow()
            assertEquals(1, pair.client.deliver())
            assertIs<NetEvent.InputReceived>(pair.server.receive().getOrThrow()!!)
        }

        pair.client.send(Disconnect("reconnect")).getOrThrow()
        assertEquals(NetSessionState.DISCONNECTED, pair.client.state)
        assertEquals(1, pair.client.deliver())
        assertIs<NetEvent.Disconnected>(pair.server.receive().getOrThrow()!!)
        assertEquals(NetSessionState.DISCONNECTED, pair.server.state)

        val hello = pair.client.connect().getOrThrow()!!
        assertEquals(0L, hello.sequence)
        assertEquals("", pair.client.sessionId)
        assertEquals(1, pair.client.deliver())

        val secondWelcome = assertIs<NetEvent.Connected>(pair.server.receive().getOrThrow()!!)
        assertNotEquals(firstSession, secondWelcome.sessionId)
        assertEquals(secondWelcome.sessionId, pair.server.sessionId)

        assertEquals(1, pair.server.deliver())
        val clientWelcome = assertIs<NetEvent.Connected>(pair.client.receive().getOrThrow()!!)
        assertEquals(secondWelcome.sessionId, clientWelcome.sessionId)

        val input = pair.client.sendInput(emptyList()).getOrThrow()
        assertEquals(1L, input.sequence, "reconnect must not reuse stale outgoing sequence state")
        assertEquals(1, pair.client.deliver())
        assertIs<NetEvent.InputReceived>(pair.server.receive().getOrThrow()!!)
    }

    @Test
    fun `heartbeat ping is answered with a pong carrying the same nonce`() {
        val pair = LoopbackSession.pair("player-1")
        handshake(pair)

        val ping = pair.client.sendPing(nonce = 42L).getOrThrow()
        assertEquals(NetPayloadType.PING, ping.type)
        assertEquals(1, pair.client.deliver())

        val received = assertIs<NetEvent.PingReceived>(pair.server.receive().getOrThrow()!!)
        assertEquals(42L, received.nonce)

        assertEquals(1, pair.server.deliver())
        val answered = assertIs<NetEvent.PongReceived>(pair.client.receive().getOrThrow()!!)
        assertEquals(42L, answered.nonce)
    }

    @Test
    fun `heartbeat frames require an established session`() {
        val pair = LoopbackSession.pair("player-1")
        assertEquals(NetErrorCode.HANDSHAKE_REQUIRED, failureCode(pair.client.sendPing()))
    }

    @Test
    fun `tick arithmetic is checked and never panics`() {
        val pair = LoopbackSession.pair("player-1")
        handshake(pair)

        assertEquals(Long.MAX_VALUE, pair.client.tick(Long.MAX_VALUE).getOrThrow())
        assertEquals(NetErrorCode.TICK_OVERFLOW, failureCode(pair.client.tick(1)))
        assertEquals(NetErrorCode.INVALID_TICK, failureCode(pair.client.tick(-1)))
    }

    @Test
    fun `closed session rejects sends`() {
        val pair = LoopbackSession.pair("player-1")
        handshake(pair)
        pair.client.close()

        assertEquals(NetErrorCode.DISCONNECTED, failureCode(pair.client.sendReady()))
    }

    @Test
    fun `same script twice produces identical envelopes and bytes`() {
        val first = deterministicScript()
        val second = deterministicScript()

        assertEquals(first, second)
        assertContentEquals(
            first.joinToString("\n").toByteArray(Charsets.UTF_8),
            second.joinToString("\n").toByteArray(Charsets.UTF_8),
        )
    }

    private fun handshake(pair: LoopbackPair): NetEvent.Connected {
        assertTrue(pair.server.connect().isSuccess())
        val hello = pair.client.connect().getOrThrow()!!
        assertEquals(NetPayloadType.CLIENT_HELLO, hello.type)
        assertEquals(0L, hello.sequence)
        assertEquals(1, pair.client.deliver())

        val serverEvent = assertIs<NetEvent.Connected>(pair.server.receive().getOrThrow()!!)
        assertEquals(1, pair.server.deliver())
        val clientEvent = assertIs<NetEvent.Connected>(pair.client.receive().getOrThrow()!!)

        assertEquals(serverEvent.sessionId, clientEvent.sessionId)
        assertEquals(clientEvent.sessionId, pair.client.sessionId)
        assertEquals(pair.server.sessionId, pair.client.sessionId)
        assertEquals(NetSessionState.CONNECTED, pair.client.state)
        assertEquals(NetSessionState.CONNECTED, pair.server.state)
        return clientEvent
    }

    private fun deterministicScript(): List<String> {
        val pair = LoopbackSession.pair("player-1", seed = 11)
        val log = mutableListOf<String>()

        pair.server.connect().getOrThrow()
        log += NetJson.encode(pair.client.connect().getOrThrow()!!).getOrThrow()
        pair.client.deliver()
        pair.server.receive().getOrThrow()

        val welcome = requireNotNull(pair.server.peekOutbound()) { "server did not queue a welcome" }
        log += NetJson.encode(welcome).getOrThrow()
        pair.server.deliver()
        pair.client.receive().getOrThrow()

        log += NetJson.encode(pair.client.sendReady().getOrThrow()).getOrThrow()
        pair.client.deliver()
        pair.server.receive().getOrThrow()

        val input = pair.client.sendInput(
            listOf(NetCommand("thrust", linkedMapOf("z" to "1", "a" to "2"))),
        ).getOrThrow()
        log += NetJson.encode(input).getOrThrow()
        pair.client.deliver()
        pair.server.receive().getOrThrow()

        log += pair.client.sessionId
        return log
    }

    private fun failureCode(result: Result<*>): NetErrorCode {
        val failure = result as? Result.Failure ?: fail("Expected a failure, got $result")
        val error = failure.error as? NetProtocolException
            ?: fail("Expected NetProtocolException, got ${failure.error}")
        return error.code
    }
}
