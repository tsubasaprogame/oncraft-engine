package org.oncraft.net

import org.junit.jupiter.api.Test
import org.oncraft.core.errors.Result
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ApplicationCommandNetJsonTest {

    private fun request(
        requestId: Long = 1L,
        commandId: String = "cmd-1",
        commandType: String = "quest.accept",
        pocketId: String = "default",
        pocketGeneration: Long = 0L,
        payload: String = """{"step":1}""",
    ) = ApplicationCommandRequest(requestId, commandId, commandType, pocketId, pocketGeneration, payload)

    private fun result(
        requestId: Long = 1L,
        commandId: String = "cmd-1",
        status: ApplicationCommandStatus = ApplicationCommandStatus.UNAVAILABLE,
        outcomeCode: String = "NO_HANDLER",
        committedHostTick: Long? = null,
        payload: String? = null,
    ) = ApplicationCommandResult(requestId, commandId, status, outcomeCode, committedHostTick, payload)

    private fun env(payload: NetPayload, type: NetPayloadType = payload.type, sessionId: String = "s1", playerId: String = "p1", seq: Long = 1L, tick: Long = 0L) =
        NetEnvelope(NetProtocol.CURRENT_VERSION, type, sessionId, playerId, seq, tick, payload)

    @Test
    fun `application command request round trips canonically`() {
        val envelope = env(request())
        val encoded = NetJson.encode(envelope).getOrThrow()
        val decoded = NetJson.decode(encoded).getOrThrow()
        assertEquals(envelope, decoded)
        assertEquals(encoded, NetJson.encode(decoded).getOrThrow())
        assertTrue(encoded.contains("\"type\":\"applicationCommandRequest\""))
    }

    @Test
    fun `application command result round trips canonically and omits absent fields`() {
        val envelope = env(result())
        val encoded = NetJson.encode(envelope).getOrThrow()
        val decoded = NetJson.decode(encoded).getOrThrow()
        assertEquals(envelope, decoded)
        assertTrue(!encoded.contains("committedHostTick"))
        assertEquals(1, Regex("\"payload\"").findAll(encoded).count())
    }

    @Test
    fun `strict malformed unknown oversize and utf8 cases are rejected`() {
        val bad = listOf(
            env(request(requestId = 0L)),
            env(request(requestId = Long.MAX_VALUE)),
            env(request(commandId = "")),
            env(request(commandId = "bad space")),
            env(request(commandType = "Quest.Accept")),
            env(request(commandType = "effect")),
            env(request(commandType = "admin")),
            env(request(commandType = "admin.quest")),
            env(request(commandType = "director.path")),
            env(request(pocketId = "bad\uD800")),
            env(request(pocketId = "")),
            env(request(pocketId = " leading")),
            env(request(pocketGeneration = -1L)),
            env(request(payload = "a".repeat(2049))),
            env(request(payload = "é".repeat(1025))), // >2048 UTF-8 bytes
            env(result(status = ApplicationCommandStatus.UNAVAILABLE, committedHostTick = 1L)),
            env(result(status = ApplicationCommandStatus.STALE_LOCATION, payload = "x")),
            env(result(status = ApplicationCommandStatus.ACCEPTED, committedHostTick = null)),
            env(result(status = ApplicationCommandStatus.REJECTED, committedHostTick = 1L)),
        )
        bad.forEach { envelope ->
            assertIs<Result.Failure>(NetJson.validate(envelope), "expected invalid application envelope")
        }

        // unknown field / duplicate field (scoped strict parse for new types)
        val unknown = """{"schemaVersion":1,"type":"applicationCommandRequest","sessionId":"s1","playerId":"p1","sequence":1,"tick":0,"payload":{"requestId":1,"commandId":"cmd-1","commandType":"quest.accept","pocketId":"default","pocketGeneration":0,"payload":"{}","extra":1}}"""
        assertIs<Result.Failure>(NetJson.decode(unknown))
        val duplicate = """{"schemaVersion":1,"type":"applicationCommandRequest","sessionId":"s1","playerId":"p1","sequence":1,"tick":0,"payload":{"requestId":1,"requestId":2,"commandId":"cmd-1","commandType":"quest.accept","pocketId":"default","pocketGeneration":0,"payload":"{}"}}"""
        assertIs<Result.Failure>(NetJson.decode(duplicate))
        assertIs<Result.Failure>(NetJson.decode(unknown.replace(",\"extra\":1", "") + " {}"))
        assertIs<Result.Failure>(NetJson.decode(NetJson.encode(env(result())).getOrThrow().replace("\"outcomeCode\":\"NO_HANDLER\"", "\"outcomeCode\":\"NO_HANDLER\",\"payload\":null")))

        // unpaired surrogate via manual JSON string literal is not representable in JSON safely; validate direct object
        val surrogate = request(payload = "ok\uD800bad")
        assertIs<Result.Failure>(NetJson.validate(env(surrogate)))
    }

    @Test
    fun `loopback session direction handshake and replay are enforced for application commands`() {
        val pair = LoopbackSession.pair("client", serverPlayerId = "host")
        pair.server.connect().getOrThrow()
        pair.client.connect().getOrThrow()
        assertEquals(1,pair.client.deliver());pair.server.receive().getOrThrow()
        assertEquals(1,pair.server.deliver());pair.client.receive().getOrThrow()
        assertIs<Result.Failure>(pair.client.send(request())) // welcome alone is not Ready
        pair.client.sendReady().getOrThrow();assertEquals(1,pair.client.deliver());pair.server.receive().getOrThrow()
        val sent = pair.client.send(request()).getOrThrow();assertEquals(1,pair.client.deliver())
        val event = assertIs<NetEvent.ApplicationCommandRequested>(pair.server.receive().getOrThrow())
        assertEquals("cmd-1",event.request.commandId)
        assertIs<Result.Failure>(pair.server.send(request(requestId=2)))
        assertIs<Result.Failure>(pair.client.send(result()))
        assertIs<Result.Failure>(pair.server.receive(sent)) // duplicate wire sequence
        pair.server.send(result()).getOrThrow();assertEquals(1,pair.server.deliver())
        assertIs<NetEvent.ApplicationCommandResultReceived>(pair.client.receive().getOrThrow())
        val next=pair.client.send(request(requestId=2)).getOrThrow()
        assertIs<Result.Failure>(pair.server.receive(next.copy(playerId="other-player")))
        assertEquals(1,pair.client.deliver());assertIs<NetEvent.ApplicationCommandRequested>(pair.server.receive().getOrThrow())

    }

    private fun <T> Result<T>.getOrThrow(): T = when (this) {
        is Result.Success -> value
        is Result.Failure -> error("Expected success but got ${error.message}")
    }
}
