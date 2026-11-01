package org.oncraft.render.lwjgl

import org.junit.jupiter.api.Test
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderProtocolError
import org.oncraft.render.api.RenderShip
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RenderClientTest {
    @Test
    fun `stale snapshot stays rejected after the newest one was consumed`() {
        FakeServer().use { server ->
            RenderClient(server.port).use { client ->
                server.send(snapshot(sequence = 2))
                assertEquals(2, awaitValue { client.consumeLatestSnapshot() }.sequence)

                server.send(snapshot(sequence = 1))

                Thread.sleep(100)
                assertNull(client.consumeLatestSnapshot())
            }
        }
    }

    @Test
    fun `system switch accepts a new sequence epoch`() {
        FakeServer().use { server ->
            RenderClient(server.port).use { client ->
                server.send(snapshot(sequence = 5, systemId = "sol"))
                assertEquals(5, awaitValue { client.consumeLatestSnapshot() }.sequence)

                server.send(snapshot(sequence = 1, systemId = "alpha"))

                val restored = awaitValue { client.consumeLatestSnapshot() }
                assertEquals("alpha", restored.systemId)
                assertEquals(1, restored.sequence)
            }
        }
    }

    @Test
    fun `location refresh error yields to an authoritative snapshot title`() {
        FakeServer().use { server ->
            RenderClient(server.port).use { client ->
                val feedback = CommandFeedbackReducer()
                server.send(RenderProtocolError(code = "LOCATION_REFRESH_FAILED", message = "Unavailable"))
                val protocolError = awaitValue { client.protocolError() }
                assertEquals(
                    "OnCraft — ERROR LOCATION_REFRESH_FAILED: Unavailable",
                    feedback.reduce(emptyList(), protocolError),
                )

                server.send(snapshot(sequence = 1, systemId = "alpha"))

                val recovered = awaitValue { client.consumeLatestSnapshot() }
                assertNull(client.protocolError())
                assertNull(feedback.reduce(emptyList(), client.protocolError()))
                assertEquals("SPACE", LocationPresentation(recovered).title)
            }
        }
    }

    @Test
    fun `interaction refresh error yields to an authoritative snapshot title`() {
        FakeServer().use { server ->
            RenderClient(server.port).use { client ->
                val feedback = CommandFeedbackReducer()
                server.send(RenderProtocolError(code = "INTERACTION_REFRESH_FAILED", message = "Unavailable"))
                val protocolError = awaitValue { client.protocolError() }
                assertEquals(
                    "OnCraft — ERROR INTERACTION_REFRESH_FAILED: Unavailable",
                    feedback.reduce(emptyList(), protocolError),
                )

                server.send(snapshot(sequence = 1, systemId = "alpha"))

                val recovered = awaitValue { client.consumeLatestSnapshot() }
                assertNull(client.protocolError())
                assertNull(feedback.reduce(emptyList(), client.protocolError()))
                assertEquals("SPACE", LocationPresentation(recovered).title)
            }
        }
    }

    @Test
    fun `commands acknowledgements and protocol errors cross the socket`() {
        FakeServer().use { server ->
            RenderClient(server.port).use { client ->
                val command = RenderCommand(
                    commandId = "cmd-1",
                    kind = RenderCommandKind.SET_AUTOPILOT,
                    x = 20,
                    y = 30,
                )
                server.send(CommandAck(commandId = "cmd-1", accepted = true))
                server.send(RenderProtocolError(code = "BAD_MESSAGE", message = "Rejected"))

                assertEquals(true, awaitValue { client.ackFor("cmd-1") }?.accepted)
                assertEquals("BAD_MESSAGE", awaitValue { client.protocolError() }?.code)
                client.send(command)
                assertEquals(command, RenderJson.decodeCommand(server.readLine()))
            }
        }
    }

    @Test
    fun `acknowledgements retain newest bounded window`() {
        FakeServer().use { server ->
            RenderClient(server.port, acknowledgementRetention = 2).use { client ->
                listOf("first", "second", "third").forEach { id ->
                    server.send(CommandAck(commandId = id, accepted = true))
                }

                assertEquals(true, awaitValue { client.ackFor("third") }?.accepted)
                assertNull(client.ackFor("first"))
                assertEquals(true, client.ackFor("second")?.accepted)
            }
        }
    }

    private fun snapshot(sequence: Long, systemId: String = "sol") = RenderSnapshot(
        sequence = sequence,
        tick = sequence,
        systemId = systemId,
        worldPhase = RenderWorldPhase.PLANNING,
        ships = listOf(
            RenderShip(
                id = "player",
                player = true,
                position = org.oncraft.render.api.RenderPoint(1f, 2f),
                heading = 0.0,
                speed = 0.0,
                hullHp = 100,
                maxHullHp = 100,
                shieldHp = 0,
                maxShieldHp = 0,
                modelId = "scout",
                modules = emptyList(),
            ),
        ),
        bodies = emptyList(),
    )

    private fun <T> awaitValue(read: () -> T?): T {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (System.nanoTime() < deadline) {
            read()?.let { return it }
            Thread.sleep(5)
        }
        error("Timed out waiting for socket message")
    }

    private class FakeServer : Closeable {
        private val socket = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        private val accepted = CountDownLatch(1)
        @Volatile
        private var writer: java.io.BufferedWriter? = null
        @Volatile
        private var reader: java.io.BufferedReader? = null

        val port: Int
            get() = socket.localPort

        private val worker = thread(isDaemon = true, name = "render-client-test-server") {
            socket.accept().use { client ->
                writer = client.getOutputStream().bufferedWriter(Charsets.UTF_8)
                reader = client.getInputStream().bufferedReader(Charsets.UTF_8)
                accepted.countDown()
                while (!socket.isClosed && !client.isClosed) {
                    Thread.sleep(50)
                }
            }
        }

        fun send(message: Any) {
            awaitConnected()
            val output = requireNotNull(writer)
            synchronized(output) {
                output.write(RenderJson.encode(message))
                output.newLine()
                output.flush()
            }
        }

        fun readLine(): String {
            awaitConnected()
            return requireNotNull(reader).readLine() ?: error("Client closed the connection")
        }

        private fun awaitConnected() {
            check(accepted.await(5, TimeUnit.SECONDS)) { "Client did not connect" }
        }

        override fun close() {
            socket.close()
            writer?.close()
            reader?.close()
            worker.join(1_000)
        }
    }
}
