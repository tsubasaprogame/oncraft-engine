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
    fun `accepted snapshot reaches sink and clears recoverable error`() {
        FakeServer().use { server ->
            val accepted = java.util.concurrent.ConcurrentLinkedQueue<RenderSnapshot>()
            RenderClient(server.port, snapshotSink = { snapshot -> accepted += snapshot; true }).use { client ->
                server.send(RenderProtocolError(code = "LOCATION_REFRESH_FAILED", message = "Unavailable"))
                awaitValue { client.protocolError() }

                server.send(snapshot(sequence = 1))

                val forwarded = awaitValue {
                    accepted.peek()?.takeIf { client.protocolError() == null }
                }
                assertEquals(1, forwarded.sequence)
                assertNull(client.protocolError())
            }
        }
    }

    @Test
    fun `rejected snapshot does not clear recoverable error`() {
        FakeServer().use { server ->
            RenderClient(server.port, snapshotSink = { false }).use { client ->
                server.send(RenderProtocolError(code = "INTERACTION_REFRESH_FAILED", message = "Unavailable"))
                awaitValue { client.protocolError() }

                server.send(snapshot(sequence = 1))

                Thread.sleep(100)
                assertEquals("INTERACTION_REFRESH_FAILED", client.protocolError()?.code)
            }
        }
    }

    @Test
    fun `schema mismatch is not forwarded to sink`() {
        FakeServer().use { server ->
            val accepted = java.util.concurrent.ConcurrentLinkedQueue<RenderSnapshot>()
            RenderClient(server.port, snapshotSink = { snapshot -> accepted += snapshot; true }).use {
                server.send(snapshot(sequence = 1).copy(schemaVersion = -1))

                Thread.sleep(100)
                assertNull(accepted.peek())
            }
        }
    }

    @Test
    fun `commands acknowledgements and protocol errors cross the socket`() {
        FakeServer().use { server ->
            RenderClient(server.port, snapshotSink = { true }).use { client ->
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
            RenderClient(
                server.port,
                acknowledgementRetention = 2,
                snapshotSink = { true },
            ).use { client ->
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
