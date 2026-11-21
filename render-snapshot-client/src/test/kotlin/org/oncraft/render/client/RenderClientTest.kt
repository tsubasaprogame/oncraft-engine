package org.oncraft.render.client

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
import java.net.Socket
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
            val processed = CountDownLatch(1)
            RenderClient(server.port, snapshotSink = { processed.countDown(); false }).use { client ->
                server.send(RenderProtocolError(code = "INTERACTION_REFRESH_FAILED", message = "Unavailable"))
                awaitValue { client.protocolError() }

                server.send(snapshot(sequence = 1))

                kotlin.test.assertTrue(processed.await(5, TimeUnit.SECONDS))
                assertEquals("INTERACTION_REFRESH_FAILED", client.protocolError()?.code)
            }
        }
    }

    @Test
    fun `schema mismatch is reported and not forwarded to sink`() {
        FakeServer().use { server ->
            val accepted = java.util.concurrent.ConcurrentLinkedQueue<RenderSnapshot>()
            RenderClient(server.port, snapshotSink = { snapshot -> accepted += snapshot; true }).use { client ->
                server.send(snapshot(sequence = 1).copy(schemaVersion = -1))

                assertEquals("INCOMPATIBLE_SCHEMA", awaitValue { client.protocolError() }?.code)
                assertNull(accepted.peek())
            }
        }
    }

    @Test
    fun `disconnect is visible and later sends are safe`() {
        FakeServer().use { server ->
            RenderClient(server.port, snapshotSink = { true }).use { client ->
                server.disconnect()

                assertEquals("DISCONNECTED", awaitValue { client.protocolError() }?.code)
                client.send(RenderCommand(commandId = "after-close", kind = RenderCommandKind.START_TURN))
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

    @Test
    fun `non positive acknowledgement retention is rejected before connecting`() {
        val error = kotlin.test.assertFailsWith<IllegalArgumentException> {
            RenderClient(port = 1, acknowledgementRetention = 0, snapshotSink = { true })
        }

        assertEquals("acknowledgementRetention must be positive", error.message)
    }

    @Test
    fun `accepted compatible snapshot clears incompatible schema error`() {
        FakeServer().use { server ->
            val accepted = java.util.concurrent.ConcurrentLinkedQueue<RenderSnapshot>()
            RenderClient(server.port, snapshotSink = { snapshot -> accepted += snapshot; true }).use { client ->
                server.send(snapshot(sequence = 1).copy(schemaVersion = -1))
                assertEquals("INCOMPATIBLE_SCHEMA", awaitValue { client.protocolError() }?.code)

                server.send(snapshot(sequence = 2))

                val forwarded = awaitValue {
                    accepted.peek()?.takeIf { client.protocolError() == null }
                }
                assertEquals(2, forwarded.sequence)
                assertNull(client.protocolError())
            }
        }
    }

    @Test
    fun `accepted snapshot clears interaction refresh error`() {
        FakeServer().use { server ->
            val accepted = java.util.concurrent.ConcurrentLinkedQueue<RenderSnapshot>()
            RenderClient(server.port, snapshotSink = { snapshot -> accepted += snapshot; true }).use { client ->
                server.send(RenderProtocolError(code = "INTERACTION_REFRESH_FAILED", message = "Unavailable"))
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
    fun `accepted snapshot without previous error keeps protocol error empty`() {
        FakeServer().use { server ->
            val accepted = java.util.concurrent.ConcurrentLinkedQueue<RenderSnapshot>()
            RenderClient(server.port, snapshotSink = { snapshot -> accepted += snapshot; true }).use { client ->
                server.send(snapshot(sequence = 1))
                server.send(CommandAck(commandId = "after-clean-snapshot", accepted = true))

                assertEquals(true, awaitValue { client.ackFor("after-clean-snapshot") }?.accepted)
                assertEquals(1, awaitValue { accepted.peek() }.sequence)
                assertNull(client.protocolError())
            }
        }
    }

    @Test
    fun `accepted snapshot preserves non recoverable protocol error`() {
        FakeServer().use { server ->
            val accepted = java.util.concurrent.ConcurrentLinkedQueue<RenderSnapshot>()
            RenderClient(server.port, snapshotSink = { snapshot -> accepted += snapshot; true }).use { client ->
                server.send(RenderProtocolError(code = "BAD_MESSAGE", message = "Rejected"))
                awaitValue { client.protocolError() }

                server.send(snapshot(sequence = 1))
                server.send(CommandAck(commandId = "after-bad-message-snapshot", accepted = true))

                assertEquals(true, awaitValue { client.ackFor("after-bad-message-snapshot") }?.accepted)
                assertEquals(1, awaitValue { accepted.peek() }.sequence)
                assertEquals("BAD_MESSAGE", client.protocolError()?.code)
            }
        }
    }

    @Test
    fun `delta is applied on top of the last full snapshot`() {
        FakeServer().use { server ->
            val accepted = java.util.concurrent.ConcurrentLinkedQueue<RenderSnapshot>()
            RenderClient(server.port, snapshotSink = { snapshot -> accepted += snapshot; true }).use { client ->
                server.send(snapshot(sequence = 1))
                // Ждём именно первый полный кадр, а не «хоть что-нибудь»:
                // очередь растёт, и peek() вернул бы устаревший элемент.
                awaitValue { accepted.peek()?.takeIf { it.sequence == 1L } }

                server.send(delta(sequence = 2, baseSequence = 1, hullHp = 42, x = 9f))

                // В очереди к этому моменту два кадра: полный (1) и дельта (2).
                val updated = awaitValue { accepted.firstOrNull { it.sequence == 2L } }
                assertEquals(42, updated.ships.single().hullHp)
                assertEquals(9f, updated.ships.single().position.x)
                assertEquals(2, updated.tick)
            }
        }
    }

    @Test
    fun `delta with unknown base is dropped and full snapshot still works`() {
        FakeServer().use { server ->
            val accepted = java.util.concurrent.ConcurrentLinkedQueue<RenderSnapshot>()
            RenderClient(server.port, snapshotSink = { snapshot -> accepted += snapshot; true }).use { client ->
                // Дельта без предварительного полного снапшота — базы нет.
                server.send(delta(sequence = 2, baseSequence = 1, hullHp = 1, x = 1f))
                server.send(CommandAck(commandId = "after-orphan-delta", accepted = true))
                assertEquals(true, awaitValue { client.ackFor("after-orphan-delta") }?.accepted)
                assertNull(accepted.peek(), "дельта без базы не должна доходить до рендера")

                server.send(snapshot(sequence = 5))
                assertEquals(5, awaitValue { accepted.peek()?.takeIf { it.sequence == 5L } }.sequence)
            }
        }
    }

    @Test
    fun `delta with mismatched base is dropped`() {
        FakeServer().use { server ->
            val accepted = java.util.concurrent.ConcurrentLinkedQueue<RenderSnapshot>()
            RenderClient(server.port, snapshotSink = { snapshot -> accepted += snapshot; true }).use { client ->
                server.send(snapshot(sequence = 7))
                awaitValue { accepted.peek()?.takeIf { it.sequence == 7L } }

                // База 1, а у клиента 7 — дельта не стыкуется.
                server.send(delta(sequence = 8, baseSequence = 1, hullHp = 1, x = 1f))
                server.send(CommandAck(commandId = "after-stale-delta", accepted = true))
                assertEquals(true, awaitValue { client.ackFor("after-stale-delta") }?.accepted)

                assertEquals(7, accepted.peek().sequence, "устаревшая дельта игнорируется")
            }
        }
    }

    @Test
    fun `delta with incompatible schema is reported`() {
        FakeServer().use { server ->
            val accepted = java.util.concurrent.ConcurrentLinkedQueue<RenderSnapshot>()
            RenderClient(server.port, snapshotSink = { snapshot -> accepted += snapshot; true }).use { client ->
                server.send(snapshot(sequence = 1))
                awaitValue { accepted.peek()?.takeIf { it.sequence == 1L } }

                server.send(delta(sequence = 2, baseSequence = 1, hullHp = 5, x = 1f).copy(schemaVersion = -1))

                assertEquals("INCOMPATIBLE_SCHEMA", awaitValue { client.protocolError() }?.code)
                assertEquals(1, accepted.peek().sequence, "дельта с чужой схемой не применяется")
            }
        }
    }

    @Test
    fun `rejected delta does not advance assembled state`() {
        FakeServer().use { server ->
            RenderClient(server.port, snapshotSink = { false }).use { client ->
                server.send(snapshot(sequence = 1))
                // Рендер отказался принять полный снапшот — база не запоминается.
                server.send(delta(sequence = 2, baseSequence = 1, hullHp = 1, x = 1f))
                server.send(CommandAck(commandId = "after-rejected", accepted = true))
                assertEquals(true, awaitValue { client.ackFor("after-rejected") }?.accepted)
                assertNull(client.protocolError(), "отказ рендера — не ошибка протокола")
            }
        }
    }

    private fun delta(sequence: Long, baseSequence: Long, hullHp: Int, x: Float) =
        org.oncraft.render.api.RenderSnapshotDelta(
            sequence = sequence,
            baseSequence = baseSequence,
            tick = sequence,
            ships = listOf(
                org.oncraft.render.api.RenderShipDelta(
                    id = "player",
                    hullHp = hullHp,
                    position = org.oncraft.render.api.RenderPoint(x, 2f),
                ),
            ),
        )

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
        private val stop = CountDownLatch(1)
        @Volatile
        private var writer: java.io.BufferedWriter? = null
        @Volatile
        private var reader: java.io.BufferedReader? = null
        @Volatile
        private var clientSocket: Socket? = null

        val port: Int
            get() = socket.localPort

        private val worker = thread(isDaemon = true, name = "render-client-test-server") {
            socket.accept().use { client ->
                clientSocket = client
                writer = client.getOutputStream().bufferedWriter(Charsets.UTF_8)
                reader = client.getInputStream().bufferedReader(Charsets.UTF_8)
                accepted.countDown()
                stop.await()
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

        fun disconnect() {
            awaitConnected()
            clientSocket?.close()
        }

        private fun awaitConnected() {
            check(accepted.await(5, TimeUnit.SECONDS)) { "Client did not connect" }
        }

        override fun close() {
            stop.countDown()
            runCatching { socket.close() }
            runCatching { writer?.close() }
            runCatching { reader?.close() }
            worker.join(1_000)
        }
    }
}
