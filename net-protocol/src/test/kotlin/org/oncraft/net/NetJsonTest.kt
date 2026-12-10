package org.oncraft.net

import org.junit.jupiter.api.Test
import org.oncraft.core.errors.Result
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

class NetJsonTest {

    @Test
    fun `every payload round-trips through canonical JSON`() {
        val envelopes = listOf(
            envelope(
                ClientHello(protocolVersion = 1, playerName = "Pilot"),
                sequence = 0,
                tick = 0,
                sessionId = "",
            ),
            envelope(
                ServerWelcome(sessionId = "session-1", tick = 3, seed = -42),
                sequence = 0,
                tick = 3,
            ),
            envelope(ClientReady, sequence = 1, tick = 3),
            envelope(
                InputFrame(
                    tick = 4,
                    sequence = 2,
                    commands = listOf(
                        NetCommand("thrust", linkedMapOf("duration" to "2", "axis" to "1")),
                        NetCommand("scan"),
                    ),
                ),
                sequence = 2,
                tick = 4,
            ),
            envelope(
                Snapshot(tick = 5, checksum = NetChecksum.of("world"), state = "world"),
                sequence = 1,
                tick = 5,
            ),
            envelope(Ack(sequence = 2), sequence = 3, tick = 5),
            envelope(Disconnect(reason = "bye"), sequence = 4, tick = 5),
            envelope(Ping(nonce = 123), sequence = 5, tick = 5),
            envelope(Pong(nonce = 123), sequence = 6, tick = 5),
        )

        for (original in envelopes) {
            val json = NetJson.encode(original).getOrThrow()
            val decoded = NetJson.decode(json).getOrThrow()
            assertEquals(original, decoded)
            assertEquals(json, NetJson.encode(decoded).getOrThrow())
        }
    }

    @Test
    fun `canonical output has a stable field and payload order`() {
        val input = inputEnvelope()

        val expected =
            """{"schemaVersion":1,"type":"inputFrame","sessionId":"session-1","playerId":"player-1","sequence":2,"tick":4,"payload":{"tick":4,"sequence":2,"commands":[{"type":"thrust","payload":{"axis":"1","duration":"2"}}]}}"""

        assertEquals(expected, NetJson.encode(input).getOrThrow())
    }

    @Test
    fun `unknown fields are ignored at envelope payload and command levels`() {
        val canonical = NetJson.encode(inputEnvelope()).getOrThrow()
        val withUnknowns = canonical
            .replaceFirst("{", """{"futureTopLevel":{"a":1},""")
            .replaceFirst("\"payload\":{", "\"payload\":{\"futurePayload\":7,")
            .replaceFirst("""{"type":"thrust"""", """{"futureCommand":9,"type":"thrust"""")

        val decoded = NetJson.decode(withUnknowns).getOrThrow()

        assertEquals(inputEnvelope(), decoded)
        assertEquals(canonical, NetJson.encode(decoded).getOrThrow())
    }

    @Test
    fun `missing and invalid schema versions are rejected`() {
        val canonical = NetJson.encode(inputEnvelope()).getOrThrow()

        assertEquals(
            NetErrorCode.MISSING_FIELD,
            failureCode(NetJson.decode(canonical.replace("\"schemaVersion\":1,", ""))),
        )
        assertEquals(
            NetErrorCode.INVALID_FIELD,
            failureCode(NetJson.decode(canonical.replace("\"schemaVersion\":1", "\"schemaVersion\":\"1\""))),
        )
        assertEquals(
            NetErrorCode.UNSUPPORTED_VERSION,
            failureCode(NetJson.decode(canonical.replace("\"schemaVersion\":1", "\"schemaVersion\":2"))),
        )
    }

    @Test
    fun `malformed and empty JSON are rejected`() {
        assertEquals(NetErrorCode.INVALID_JSON, failureCode(NetJson.decode("{\"schemaVersion\":1,")))
        assertEquals(NetErrorCode.INVALID_JSON, failureCode(NetJson.decode("   ")))
    }

    @Test
    fun `negative non-finite and out-of-range sequence and tick are rejected`() {
        val canonical = NetJson.encode(inputEnvelope()).getOrThrow()

        assertEquals(
            NetErrorCode.INVALID_SEQUENCE,
            failureCode(NetJson.decode(canonical.replaceFirst("\"sequence\":2", "\"sequence\":-1"))),
        )
        assertEquals(
            NetErrorCode.INVALID_TICK,
            failureCode(NetJson.decode(canonical.replaceFirst("\"tick\":4", "\"tick\":-1"))),
        )
        assertEquals(
            NetErrorCode.INVALID_SEQUENCE,
            failureCode(NetJson.decode(canonical.replaceFirst("\"sequence\":2", "\"sequence\":\"NaN\""))),
        )
        assertEquals(
            NetErrorCode.INVALID_TICK,
            failureCode(NetJson.decode(canonical.replaceFirst("\"tick\":4", "\"tick\":\"Infinity\""))),
        )
        assertEquals(
            NetErrorCode.INVALID_SEQUENCE,
            failureCode(
                NetJson.decode(
                    canonical.replaceFirst("\"sequence\":2", "\"sequence\":9223372036854775808"),
                ),
            ),
        )
        assertEquals(
            NetErrorCode.INVALID_TICK,
            failureCode(
                NetJson.decode(canonical.replaceFirst("\"payload\":{\"tick\":4", "\"payload\":{\"tick\":-1")),
            ),
        )
    }

    @Test
    fun `missing and unknown message types are rejected`() {
        val canonical = NetJson.encode(inputEnvelope()).getOrThrow()

        assertEquals(
            NetErrorCode.UNKNOWN_MESSAGE_TYPE,
            failureCode(NetJson.decode(canonical.replace("\"type\":\"inputFrame\"", "\"type\":\"futureFrame\""))),
        )

        val withoutType =
            """{"schemaVersion":1,"sessionId":"session-1","playerId":"player-1","sequence":1,"tick":1,"payload":{}}"""
        assertEquals(NetErrorCode.MISSING_FIELD, failureCode(NetJson.decode(withoutType)))
    }

    @Test
    fun `missing payload is rejected`() {
        val json =
            """{"schemaVersion":1,"type":"clientReady","sessionId":"session-1","playerId":"player-1","sequence":1,"tick":1}"""

        assertEquals(NetErrorCode.MISSING_FIELD, failureCode(NetJson.decode(json)))
    }

    @Test
    fun `envelope type must match the payload type`() {
        val mismatched = envelope(ClientReady, sequence = 1, tick = 1)
            .copy(type = NetPayloadType.ACK)

        assertEquals(NetErrorCode.INVALID_FIELD, failureCode(NetJson.encode(mismatched)))
    }

    @Test
    fun `command payload keys are sorted regardless of insertion order`() {
        val first = commandEnvelope(linkedMapOf("z" to "26", "a" to "1", "m" to "13"))
        val second = commandEnvelope(linkedMapOf("a" to "1", "m" to "13", "z" to "26"))

        val firstJson = NetJson.encode(first).getOrThrow()
        val secondJson = NetJson.encode(second).getOrThrow()

        assertEquals(firstJson, secondJson)
        assertTrue(firstJson.contains("""{"a":"1","m":"13","z":"26"}"""))
        assertEquals(firstJson, NetJson.encode(NetJson.decode(firstJson).getOrThrow()).getOrThrow())
    }

    @Test
    fun `same envelope twice produces identical text and bytes`() {
        val envelope = inputEnvelope()

        val first = NetJson.encode(envelope).getOrThrow()
        val second = NetJson.encode(envelope).getOrThrow()

        assertEquals(first, second)
        assertContentEquals(
            NetJson.encodeBytes(envelope).getOrThrow(),
            NetJson.encodeBytes(envelope).getOrThrow(),
        )
        assertEquals(first, NetJson.encodeBytes(envelope).getOrThrow().toString(Charsets.UTF_8))
    }

    private fun commandEnvelope(payload: Map<String, String>): NetEnvelope = envelope(
        InputFrame(
            tick = 1,
            sequence = 1,
            commands = listOf(NetCommand("move", payload)),
        ),
        sequence = 1,
        tick = 1,
    )

    private fun inputEnvelope(): NetEnvelope = envelope(
        InputFrame(
            tick = 4,
            sequence = 2,
            commands = listOf(
                NetCommand("thrust", linkedMapOf("duration" to "2", "axis" to "1")),
            ),
        ),
        sequence = 2,
        tick = 4,
    )

    private fun envelope(
        payload: NetPayload,
        sequence: Long,
        tick: Long,
        sessionId: String = "session-1",
    ): NetEnvelope = NetEnvelope(
        schemaVersion = NetProtocol.CURRENT_VERSION,
        type = payload.type,
        sessionId = sessionId,
        playerId = "player-1",
        sequence = sequence,
        tick = tick,
        payload = payload,
    )

    private fun failureCode(result: Result<*>): NetErrorCode {
        val failure = result as? Result.Failure ?: fail("Expected a failure, got $result")
        val error = failure.error as? NetProtocolException
            ?: fail("Expected NetProtocolException, got ${failure.error}")
        return error.code
    }
}
