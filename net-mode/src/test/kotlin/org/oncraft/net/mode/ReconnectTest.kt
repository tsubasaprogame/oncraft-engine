package org.oncraft.net.mode

import org.junit.jupiter.api.Test
import org.oncraft.core.errors.Result
import org.oncraft.net.NetCommand
import org.oncraft.net.NetErrorCode
import org.oncraft.net.NetEvent
import org.oncraft.net.NetProtocolException
import org.oncraft.net.NetRole
import org.oncraft.net.NetSession
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ReconnectTest {

    @Test
    fun `client reconnects automatically inside the grace window and keeps its player`() {
        val host = NetworkHost.bind(port = 0, reconnectGraceTicks = 200).getOrThrow()
        val client = NetworkClient.connect(
            playerId = "player-1",
            port = host.port,
            reconnect = ReconnectPolicy(
                initialDelayMillis = 5,
                maxDelayMillis = 20,
                connectTimeoutMillis = 500,
            ),
            heartbeat = HeartbeatOptions(intervalMillis = 20, timeoutMillis = 500),
        ).getOrThrow()
        try {
            awaitCondition(message = "handshake did not complete") {
                client.poll()
                host.poll()
                client.ready && host.readyPlayerIds == listOf("player-1")
            }
            client.sendInput(listOf(NetCommand("thrust", mapOf("amount" to "1")))).getOrThrow()
            awaitCondition(message = "input did not arrive") {
                host.poll()
                host.pendingInputCount == 1
            }
            host.tick().getOrThrow()
            val moved = host.worldSnapshot().players.single()
            assertTrue(moved.x > 0.0, "the player must move before the simulated failure")
            val firstSession = client.sessionId

            client.simulateTransportFailure()
            awaitCondition(message = "host did not record the disconnect") {
                host.poll()
                host.disconnectedPlayerIds == listOf("player-1")
            }
            assertEquals(1, host.playerCount, "the grace window must keep the player")

            awaitCondition(message = "client did not reconnect") {
                client.poll()
                host.poll()
                client.ready && host.readyPlayerIds == listOf("player-1")
            }
            assertEquals(1, client.reconnectCount)
            assertNotEquals(firstSession, client.sessionId)
            assertEquals(emptyList(), host.disconnectedPlayerIds)
            val kept = host.worldSnapshot().players.single()
            assertTrue(kept.x >= moved.x, "reconnect must keep the authoritative position")

            val input = client.sendInput(
                listOf(NetCommand("turn", mapOf("amount" to "1"))),
            ).getOrThrow()
            awaitCondition(message = "input after reconnect did not arrive") {
                host.poll()
                host.pendingInputCount == 1
            }
            host.tick().getOrThrow()
            awaitCondition(message = "input after reconnect was not acknowledged") {
                client.poll()
                client.acknowledgements.contains(input.sequence)
            }
        } finally {
            client.close()
            host.close()
        }
    }

    @Test
    fun `bounded reconnect policy gives up and closes the client`() {
        val host = NetworkHost.bind(port = 0).getOrThrow()
        val port = host.port
        val client = NetworkClient.connect(
            playerId = "player-1",
            port = port,
            reconnect = ReconnectPolicy(
                initialDelayMillis = 5,
                maxDelayMillis = 10,
                maxAttempts = 2,
                connectTimeoutMillis = 200,
            ),
        ).getOrThrow()
        try {
            awaitCondition(message = "handshake did not complete") {
                client.poll()
                host.poll()
                client.ready
            }
            host.close()

            awaitCondition(message = "client did not give up reconnecting") {
                client.poll()
                client.closed
            }
            assertEquals(2, client.reconnectAttempts)
            val error = assertIs<NetProtocolException>(client.lastError)
            assertTrue(
                error.code == NetErrorCode.TRANSPORT_IO ||
                    error.code == NetErrorCode.TRANSPORT_CLOSED,
                "unexpected terminal error: ${error.code}",
            )
        } finally {
            client.close()
            host.close()
        }
    }

    @Test
    fun `host closes a connection that stays silent past the heartbeat window`() {
        val host = NetworkHost.bind(
            port = 0,
            reconnectGraceTicks = 100,
            heartbeatTimeoutTicks = 5,
        ).getOrThrow()
        val client = NetworkClient.connect("player-1", host.port).getOrThrow()
        try {
            awaitCondition(message = "handshake did not complete") {
                client.poll()
                host.poll()
                client.ready && host.readyPlayerIds == listOf("player-1")
            }

            var ticks = 0
            while (host.connectedClientCount > 0 && ticks < 20) {
                host.tick().getOrThrow()
                host.poll()
                ticks += 1
            }

            assertEquals(0, host.connectedClientCount)
            assertTrue(
                host.rejections.any { it.code == NetErrorCode.HEARTBEAT_TIMEOUT },
                "expected a HEARTBEAT_TIMEOUT rejection, got ${host.rejections}",
            )
            assertEquals(listOf("player-1"), host.disconnectedPlayerIds)
        } finally {
            client.close()
            host.close()
        }
    }

    @Test
    fun `client heartbeat keeps a quiet connection alive`() {
        val host = NetworkHost.bind(
            port = 0,
            reconnectGraceTicks = 100,
            heartbeatTimeoutTicks = 5,
        ).getOrThrow()
        val client = NetworkClient.connect(
            playerId = "player-1",
            port = host.port,
            heartbeat = HeartbeatOptions(intervalMillis = 1, timeoutMillis = 1_000),
        ).getOrThrow()
        try {
            awaitCondition(message = "handshake did not complete") {
                client.poll()
                host.poll()
                client.ready && host.readyPlayerIds == listOf("player-1")
            }

            repeat(12) {
                Thread.sleep(2)
                client.poll()
                host.tick().getOrThrow()
                host.poll()
            }

            assertEquals(1, host.connectedClientCount)
            assertEquals(emptyList(), host.disconnectedPlayerIds)
            assertTrue(host.rejections.isEmpty(), "heartbeat traffic must not be rejected")
        } finally {
            client.close()
            host.close()
        }
    }

    @Test
    fun `client heartbeat closes a client whose host goes silent`() {
        val server = TcpServer.bind(0).getOrThrow()
        val accepted = AtomicReference<FramedNetTransport?>(null)
        val serverThread = Thread(
            {
                when (val transport = server.accept()) {
                    is Result.Failure -> return@Thread
                    is Result.Success -> {
                        accepted.set(transport.value)
                        val session = NetSession(
                            transport = transport.value,
                            role = NetRole.SERVER,
                            playerId = "host",
                        )
                        session.connect()
                        var ready = false
                        val deadline = System.nanoTime() + 2_000_000_000L
                        while (!ready && System.nanoTime() < deadline) {
                            when (val received = session.receive()) {
                                is Result.Failure -> return@Thread
                                is Result.Success -> {
                                    if (received.value is NetEvent.Ready) ready = true
                                }
                            }
                            Thread.sleep(1)
                        }
                        // Stay connected but never answer another frame. The client's ping/pong
                        // timeout must notice and close the connection on its own.
                        while (!Thread.currentThread().isInterrupted) Thread.sleep(20)
                    }
                }
            },
            "silent-net-host",
        ).apply {
            isDaemon = true
            start()
        }
        val client = NetworkClient.connect(
            playerId = "player-1",
            port = server.port,
            heartbeat = HeartbeatOptions(intervalMillis = 10, timeoutMillis = 60),
        ).getOrThrow()
        try {
            assertTrue(client.awaitReady(2_000L), "handshake with the silent host did not complete")

            val deadline = System.nanoTime() + 2_000_000_000L
            while (!client.closed && System.nanoTime() < deadline) {
                client.poll()
                Thread.sleep(1)
            }

            assertTrue(client.closed, "the heartbeat must close a silent connection")
            val error = assertIs<NetProtocolException>(client.lastError)
            assertEquals(NetErrorCode.HEARTBEAT_TIMEOUT, error.code)
        } finally {
            client.close()
            accepted.get()?.close()
            server.close()
            serverThread.interrupt()
        }
    }

    @Test
    fun `reconnect policy grows the delay up to the cap`() {
        val policy = ReconnectPolicy(
            initialDelayMillis = 10,
            maxDelayMillis = 25,
            multiplier = 2.0,
        )
        assertEquals(20, policy.nextDelay(10))
        assertEquals(25, policy.nextDelay(20))
        assertEquals(25, policy.nextDelay(25))
    }
}
