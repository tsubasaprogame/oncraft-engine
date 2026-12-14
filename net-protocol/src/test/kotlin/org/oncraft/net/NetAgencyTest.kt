package org.oncraft.net

import org.junit.jupiter.api.Test
import org.oncraft.core.errors.Result
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * A3 wire tests: the additive capability token on the hello and the generic `effect` command.
 *
 * Two compatibility directions matter:
 * * a hello/command written by an old client (no new fields) must round-trip byte-identically;
 * * an unknown effect id must stay opaque to the protocol — the control layer rejects it, not
 *   the transport.
 */
class NetAgencyTest {

    private fun envelope(
        payload: NetPayload,
        sequence: Long = 0,
        tick: Long = 0,
        sessionId: String = "session-1",
        playerId: String = "player-1",
    ) = NetEnvelope(
        schemaVersion = NetProtocol.CURRENT_VERSION,
        type = payload.type,
        sessionId = sessionId,
        playerId = playerId,
        sequence = sequence,
        tick = tick,
        payload = payload,
    )

    private fun effectEnvelope(
        command: NetCommand,
        sequence: Long = 2,
        tick: Long = 4,
    ) = envelope(
        InputFrame(tick = tick, sequence = sequence, commands = listOf(command)),
        sequence = sequence,
        tick = tick,
    )

    private fun failureCode(result: Result<*>): NetErrorCode {
        val failure = result as? Result.Failure ?: fail("expected a failure, got $result")
        return assertIs<NetProtocolException>(failure.error).code
    }

    private fun encodeRejecting(command: NetCommand): Pair<NetErrorCode, String> {
        val failure = NetJson.encode(effectEnvelope(command)) as? Result.Failure
            ?: fail("expected ${command.type} to be rejected")
        val error = assertIs<NetProtocolException>(failure.error)
        return error.code to error.message.orEmpty()
    }

    @Test
    fun `plain hello stays byte-identical without a capability token`() {
        val hello = envelope(ClientHello(1, "Pilot"), sessionId = "")

        assertEquals(
            """{"schemaVersion":1,"type":"clientHello","sessionId":"","playerId":"player-1","sequence":0,"tick":0,"payload":{"protocolVersion":1,"playerName":"Pilot"}}""",
            NetJson.encode(hello).getOrThrow(),
        )
        assertNull((hello.payload as ClientHello).capabilityToken)
    }

    @Test
    fun `capability token is additive, ordered after the auth token and survives the handshake`() {
        val hello = envelope(
            ClientHello(1, "Pilot", authToken = "secret", capabilityToken = "cap-1"),
            sessionId = "",
        )
        val json = NetJson.encode(hello).getOrThrow()
        assertTrue(json.contains(""""authToken":"secret","capabilityToken":"cap-1""""))
        assertEquals(hello, NetJson.decode(json).getOrThrow())

        val pair = LoopbackSession.pair(
            clientPlayerId = "pilot",
            serverAuthToken = "secret",
            clientAuthToken = "secret",
            clientCapabilityToken = "cap-1",
        )
        pair.client.connect().getOrThrow()
        val sent = assertIs<ClientHello>(pair.client.peekOutbound()?.payload)

        assertEquals("secret", sent.authToken)
        assertEquals("cap-1", sent.capabilityToken)
        pair.deliverClientToServer()
        assertIs<NetEvent.Connected>((pair.server.receive() as Result.Success).value)
        pair.client.close()
        pair.server.close()
    }

    @Test
    fun `malformed capability token is rejected without echoing it`() {
        val hello = envelope(
            ClientHello(1, "Pilot", capabilityToken = "cap\nforged"),
            sessionId = "",
        )
        val failure = NetJson.encode(hello) as? Result.Failure
            ?: fail("a control character in the capability token must be rejected")
        val message = failure.error.message.orEmpty()

        assertEquals(NetErrorCode.INVALID_FIELD, assertIs<NetProtocolException>(failure.error).code)
        assertTrue(!message.contains("forged"), "the token must not leak into diagnostics: $message")
    }

    @Test
    fun `legacy command json is unchanged`() {
        val command = NetCommand("thrust", linkedMapOf("duration" to "2", "axis" to "1"))
        val json = NetJson.encode(effectEnvelope(command)).getOrThrow()

        assertTrue(json.contains("""{"type":"thrust","payload":{"axis":"1","duration":"2"}}"""))
        assertTrue(!json.contains("effectId") && !json.contains("commandId") && !json.contains("params"))
    }

    @Test
    fun `effect command has a stable canonical form and round-trips`() {
        val command = NetCommand(
            type = NetCommand.EFFECT_TYPE,
            effectId = "grant_credits",
            commandId = "cmd-1",
            params = linkedMapOf("amount" to "250"),
        )
        val envelope = effectEnvelope(command)
        val json = NetJson.encode(envelope).getOrThrow()

        assertTrue(
            json.contains(
                """{"type":"effect","effectId":"grant_credits","commandId":"cmd-1","params":{"amount":"250"},"payload":{}}""",
            ),
            json,
        )
        assertEquals(envelope, NetJson.decode(json).getOrThrow())
        assertTrue((NetJson.decode(json).getOrThrow().payload as InputFrame).commands.single().isEffect)
    }

    @Test
    fun `unknown effect ids are opaque to the protocol`() {
        val command = NetCommand(
            type = NetCommand.EFFECT_TYPE,
            effectId = "reboot_world",
            commandId = "cmd-1",
            params = emptyMap(),
        )
        val json = NetJson.encode(effectEnvelope(command)).getOrThrow()

        assertEquals(
            "reboot_world",
            NetJson.decode(json).getOrThrow().let { decoded ->
                ((decoded.payload as InputFrame).commands.single()).effectId
            },
        )
    }

    @Test
    fun `old client traffic without effect fields is still accepted`() {
        val json =
            """{"schemaVersion":1,"type":"inputFrame","sessionId":"session-1","playerId":"player-1","sequence":2,"tick":4,"payload":{"tick":4,"sequence":2,"commands":[{"type":"move","payload":{"dir":"north"}}]}}"""

        val decoded = NetJson.decode(json).getOrThrow()
        val command = (decoded.payload as InputFrame).commands.single()

        assertEquals("move", command.type)
        assertNull(command.effectId)
        assertNull(command.commandId)
        assertNull(command.params)
    }

    @Test
    fun `effect without identity fields is rejected`() {
        val noEffectId = encodeRejecting(
            NetCommand(NetCommand.EFFECT_TYPE, commandId = "cmd-1", params = emptyMap()),
        )
        assertEquals(NetErrorCode.MISSING_FIELD, noEffectId.first)

        val noCommandId = encodeRejecting(
            NetCommand(NetCommand.EFFECT_TYPE, effectId = "grant_credits", params = emptyMap()),
        )
        assertEquals(NetErrorCode.MISSING_FIELD, noCommandId.first)

        val noParams = encodeRejecting(
            NetCommand(NetCommand.EFFECT_TYPE, effectId = "grant_credits", commandId = "cmd-1"),
        )
        assertEquals(NetErrorCode.MISSING_FIELD, noParams.first)

        val blank = encodeRejecting(
            NetCommand(
                type = NetCommand.EFFECT_TYPE,
                payload = emptyMap(),
                effectId = "  ",
                commandId = "cmd-1",
                params = emptyMap(),
            ),
        )
        assertEquals(NetErrorCode.MISSING_FIELD, blank.first)
    }

    @Test
    fun `effect fields on a non-effect command are rejected`() {
        val (code, message) = encodeRejecting(
            NetCommand("thrust", effectId = "grant_credits"),
        )

        assertEquals(NetErrorCode.INVALID_FIELD, code)
        assertTrue(message.contains("effect fields"), message)
    }

    @Test
    fun `effect ids and params are bounded`() {
        val longId = "e".repeat(NetCommand.MAX_ID_CHARS + 1)
        assertEquals(
            NetErrorCode.INVALID_FIELD,
            encodeRejecting(
                NetCommand(NetCommand.EFFECT_TYPE, effectId = longId, commandId = "cmd-1", params = emptyMap()),
            ).first,
        )
        assertEquals(
            NetErrorCode.INVALID_FIELD,
            encodeRejecting(
                NetCommand(
                    NetCommand.EFFECT_TYPE,
                    effectId = "grant_credits",
                    commandId = "c".repeat(NetCommand.MAX_ID_CHARS + 1),
                    params = emptyMap(),
                ),
            ).first,
        )
        val tooMany = (1..NetJson.MAX_EFFECT_PARAMS + 1).associate { "k$it" to "v" }
        assertEquals(
            NetErrorCode.INVALID_FIELD,
            encodeRejecting(
                NetCommand(NetCommand.EFFECT_TYPE, effectId = "set_flag", commandId = "cmd-1", params = tooMany),
            ).first,
        )
        assertEquals(
            NetErrorCode.INVALID_FIELD,
            encodeRejecting(
                NetCommand(
                    NetCommand.EFFECT_TYPE,
                    effectId = "set_flag",
                    commandId = "cmd-1",
                    params = mapOf("key" to "x".repeat(NetJson.MAX_EFFECT_PARAM_CHARS + 1)),
                ),
            ).first,
        )
    }

    @Test
    fun `effect params must be a flat string object`() {
        val nested = """{"type":"effect","effectId":"set_flag","commandId":"cmd-1","params":{"key":{"a":1}},"payload":{}}"""
        val json =
            """{"schemaVersion":1,"type":"inputFrame","sessionId":"session-1","playerId":"player-1","sequence":2,"tick":4,"payload":{"tick":4,"sequence":2,"commands":[$nested]}}"""

        assertEquals(NetErrorCode.INVALID_FIELD, failureCode(NetJson.decode(json)))

        val blankKey =
            """{"schemaVersion":1,"type":"inputFrame","sessionId":"session-1","playerId":"player-1","sequence":2,"tick":4,"payload":{"tick":4,"sequence":2,"commands":[{"type":"effect","effectId":"set_flag","commandId":"cmd-1","params":{" ":"x"},"payload":{}}]}}"""
        assertEquals(NetErrorCode.INVALID_FIELD, failureCode(NetJson.decode(blankKey)))
    }
}
