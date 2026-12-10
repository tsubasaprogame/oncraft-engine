package org.oncraft.net.mode

import org.junit.jupiter.api.Test
import org.oncraft.net.InputFrame
import org.oncraft.net.NetChecksum
import org.oncraft.net.NetCommand
import org.oncraft.net.NetErrorCode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class TcpNetworkModeTest {

    @Test
    fun `host and two clients handshake exchange snapshots and acknowledgements`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val clients = mutableListOf<NetworkClient>()
        try {
            assertTrue(host.port in 1..65_535, "ephemeral port must be assigned")
            repeat(2) { index ->
                clients += NetworkClient.connect("player-${index + 1}", host.port).getOrThrow()
            }

            awaitCondition(message = "handshake did not complete") {
                clients.forEach { it.poll() }
                host.poll()
                clients.all { it.ready } &&
                    host.readyPlayerIds == listOf("player-1", "player-2")
            }

            for (tick in 1L..5L) {
                clients.forEachIndexed { index, client ->
                    client.sendInput(
                        listOf(
                            NetCommand("thrust", mapOf("amount" to "1")),
                            NetCommand("turn", mapOf("amount" to if (index == 0) "0.25" else "-0.25")),
                        ),
                    ).getOrThrow()
                }
                awaitCondition(message = "inputs for tick $tick did not arrive") {
                    host.poll()
                    host.pendingInputCount == 2
                }
                val report = host.tick().getOrThrow()
                assertEquals(tick, report.tick)
                assertEquals(2, report.acceptedInputs)
                awaitCondition(message = "snapshot for tick $tick did not reach both clients") {
                    clients.forEach { it.poll() }
                    clients.all { it.latestSnapshot?.tick == tick }
                }
            }

            val finalSnapshot = host.worldSnapshot()
            assertEquals(2, finalSnapshot.players.size)
            assertEquals(listOf("player-1", "player-2"), finalSnapshot.players.map { it.playerId })
            for (client in clients) {
                val snapshot = client.latestSnapshot!!
                assertEquals(finalSnapshot.state, snapshot.state)
                assertEquals(NetChecksum.of(finalSnapshot.state), snapshot.checksum)
                assertEquals(5, client.acknowledgements.size)
                assertTrue(
                    client.acknowledgements.zipWithNext().all { (first, second) -> second > first },
                    "acknowledgements must be monotonic",
                )
                assertTrue(client.acknowledgements.all { it > 0L })
            }
        } finally {
            clients.forEach { runCatching { it.close() } }
            host.close()
        }
    }

    @Test
    fun `duplicate and out-of-order input sequences are rejected`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val client = NetworkClient.connect("player-1", host.port).getOrThrow()
        try {
            awaitCondition(message = "handshake did not complete") {
                client.poll()
                host.poll()
                client.ready && host.readyPlayerIds == listOf("player-1")
            }

            val first = client.sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
            awaitCondition(message = "first input did not arrive") {
                host.poll()
                host.pendingInputCount == 1
            }
            host.tick().getOrThrow()
            awaitCondition(message = "first input was not acknowledged") {
                client.poll()
                client.acknowledgements.contains(first.sequence)
            }

            client.sendRaw(first)
            awaitCondition(message = "duplicate was not rejected") {
                host.poll()
                host.rejections.any { it.code == NetErrorCode.DUPLICATE_SEQUENCE }
            }

            val payload = first.payload as InputFrame
            val gapSequence = first.sequence + 2
            val gap = first.copy(
                sequence = gapSequence,
                payload = InputFrame(
                    tick = first.tick,
                    sequence = gapSequence,
                    commands = payload.commands,
                ),
            )
            client.sendRaw(gap)
            awaitCondition(message = "out-of-order input was not rejected") {
                host.poll()
                host.rejections.any { it.code == NetErrorCode.OUT_OF_ORDER_SEQUENCE }
            }

            val next = client.sendInput(listOf(NetCommand("turn", mapOf("amount" to "-1")))).getOrThrow()
            assertEquals(first.sequence + 1, next.sequence, "rejections must not consume the client sequence")
            awaitCondition(message = "valid input after rejections did not arrive") {
                host.poll()
                host.pendingInputCount == 1
            }
            host.tick().getOrThrow()
            awaitCondition(message = "valid input was not acknowledged") {
                client.poll()
                client.acknowledgements.contains(next.sequence)
            }
        } finally {
            client.close()
            host.close()
        }
    }

    @Test
    fun `disconnect and reconnect get a fresh session and keep the player`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val client = NetworkClient.connect("player-1", host.port).getOrThrow()
        var reconnected: NetworkClient? = null
        try {
            awaitCondition(message = "host did not become ready") {
                client.poll()
                host.poll()
                client.ready && host.connectedClientCount == 1 &&
                    host.readyPlayerIds == listOf("player-1")
            }
            val firstSession = client.sessionId
            assertTrue(firstSession.isNotBlank())

            client.disconnect("reconnect test")
            awaitCondition(message = "host did not notice the disconnect") {
                host.poll()
                host.connectedClientCount == 0
            }

            reconnected = NetworkClient.connect("player-1", host.port).getOrThrow()
            val fresh = reconnected!!
            awaitCondition(message = "reconnect did not become ready") {
                fresh.poll()
                host.poll()
                fresh.ready && host.connectedClientCount == 1 &&
                    host.readyPlayerIds == listOf("player-1")
            }
            assertNotEquals(firstSession, fresh.sessionId)

            val input = fresh.sendInput(listOf(NetCommand("brake", mapOf("amount" to "1")))).getOrThrow()
            assertEquals(2L, input.sequence, "reconnect starts at hello=0, ready=1")
            awaitCondition(message = "reconnected input did not arrive") {
                host.poll()
                host.pendingInputCount == 1
            }
            host.tick().getOrThrow()
            awaitCondition(message = "reconnected input was not acknowledged") {
                fresh.poll()
                fresh.acknowledgements.contains(input.sequence)
            }
            assertEquals(1, host.worldSnapshot().players.size)
        } finally {
            reconnected?.close()
            client.close()
            host.close()
        }
    }

    @Test
    fun `protocol version mismatch is reported and the client never becomes ready`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val client = NetworkClient.connect(
            playerId = "player-1",
            port = host.port,
            protocolVersion = 2,
        ).getOrThrow()
        try {
            awaitCondition(message = "version mismatch was not reported") {
                host.poll()
                host.rejections.any { it.code == NetErrorCode.PROTOCOL_VERSION_MISMATCH }
            }
            assertFalse(client.awaitReady(300L))
            assertEquals(0, host.connectedClientCount)
            assertEquals(emptyList(), host.readyPlayerIds)
        } finally {
            client.close()
            host.close()
        }
    }
}
