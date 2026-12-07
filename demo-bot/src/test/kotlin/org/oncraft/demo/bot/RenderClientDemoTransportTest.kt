package org.oncraft.demo.bot

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertTimeoutPreemptively
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderProtocolError
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.time.Duration
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RenderClientDemoTransportTest {
    @Test
    fun `send waits for its acknowledgement and snapshots retain only latest`() {
        FakeServer().use { server ->
            server.onCommand = { command ->
                server.send(CommandAck(commandId = "another-command", accepted = false))
                server.send(CommandAck(commandId = command.commandId, accepted = true))
                server.send(snapshot(sequence = 1, tick = 10))
                server.send(snapshot(sequence = 2, tick = 20))
            }
            RenderClientDemoTransport(server.port, ackTimeout = Duration.ofSeconds(1)).use { transport ->
                val command = RenderCommand(commandId = "bot-000001", kind = RenderCommandKind.SET_AUTOPILOT, x = 20, y = 30)
                val ack = transport.send(command)

                assertEquals("bot-000001", ack.commandId)
                assertTrue(ack.accepted)
                assertEquals(command, server.commands.single())
                assertEquals(2, awaitValue { transport.latestSnapshot()?.takeIf { it.sequence == 2L } }.sequence)
                assertEquals(2, transport.awaitNextSnapshot(afterSequence = 0, timeout = Duration.ofSeconds(5)).sequence)
                assertEquals(2, transport.awaitNextSnapshot(afterSequence = 1, timeout = Duration.ofSeconds(5)).sequence)
            }
        }
    }

    @Test
    fun `acknowledgement timeout is diagnostic and is not retried`() {
        FakeServer().use { server ->
            RenderClientDemoTransport(
                server.port,
                ackTimeout = Duration.ofMillis(30),
                pollInterval = Duration.ofMillis(2),
            ).use { transport ->
                val error = assertFailsWith<DemoTransportException> {
                    transport.send(RenderCommand(commandId = "bot-000001", kind = RenderCommandKind.START_TURN))
                }

                assertEquals("ACK_TIMEOUT", error.code)
                assertTrue(error.message.orEmpty().contains("bot-000001"))
                assertEquals(1, server.commands.size)
            }
        }
    }

    @Test
    fun `protocol error aborts snapshot wait`() {
        FakeServer().use { server ->
            RenderClientDemoTransport(server.port).use { transport ->
                server.send(RenderProtocolError(code = "BAD_MESSAGE", message = "Rejected"))

                val error = assertTimeoutPreemptively(Duration.ofSeconds(1)) {
                    assertFailsWith<DemoTransportException> {
                        transport.awaitNextSnapshot(afterSequence = 0, timeout = Duration.ofSeconds(5))
                    }
                }
                assertEquals("BAD_MESSAGE", error.code)
                assertEquals("BAD_MESSAGE", transport.protocolError()?.code)
            }
        }
    }

    @Test
    fun `disconnect aborts waiting and later sends`() {
        FakeServer().use { server ->
            RenderClientDemoTransport(server.port).use { transport ->
                server.disconnect()

                val waitError = assertTimeoutPreemptively(Duration.ofSeconds(1)) {
                    assertFailsWith<DemoTransportException> {
                        transport.awaitNextSnapshot(afterSequence = 0, timeout = Duration.ofSeconds(5))
                    }
                }
                assertEquals("DISCONNECTED", waitError.code)
                assertEquals("DISCONNECTED", transport.protocolError()?.code)
                val sendError = assertFailsWith<DemoTransportException> {
                    transport.send(RenderCommand(commandId = "after-close", kind = RenderCommandKind.START_TURN))
                }
                assertEquals("DISCONNECTED", sendError.code)
            }
        }
    }

    @Test
    fun `snapshot timeout consumes coalesced signal and close is diagnostic`() {
        FakeServer().use { server ->
            RenderClientDemoTransport(server.port, pollInterval = Duration.ofMillis(2)).use { transport ->
                assertNull(transport.protocolError())
                server.send(snapshot(sequence = 1, tick = 10))
                awaitValue { transport.latestSnapshot() }

                val timeout = assertFailsWith<DemoTransportException> {
                    transport.awaitNextSnapshot(afterSequence = 1, timeout = Duration.ofMillis(20))
                }
                assertEquals("SNAPSHOT_TIMEOUT", timeout.code)

                transport.close()
                assertEquals("DISCONNECTED", transport.protocolError()?.code)
                val closed = assertFailsWith<DemoTransportException> {
                    transport.send(RenderCommand(commandId = "closed", kind = RenderCommandKind.START_TURN))
                }
                assertEquals("DISCONNECTED", closed.code)
            }
        }
    }

    @Test
    fun `invalid timing arguments are rejected`() {
        assertFailsWith<IllegalArgumentException> {
            RenderClientDemoTransport(port = 1, ackTimeout = Duration.ofMillis(-1))
        }
        assertFailsWith<IllegalArgumentException> {
            RenderClientDemoTransport(port = 1, pollInterval = Duration.ZERO)
        }
        FakeServer().use { server ->
            RenderClientDemoTransport(server.port).use { transport ->
                assertFailsWith<IllegalArgumentException> {
                    transport.awaitNextSnapshot(afterSequence = 0, timeout = Duration.ofMillis(-1))
                }
            }
        }
    }

    @Test
    fun `blocked snapshot wait wakes and coalesces later publications to latest`() {
        val executor = Executors.newSingleThreadExecutor()
        try {
            FakeServer().use { server ->
                RenderClientDemoTransport(server.port).use { transport ->
                    val waiterStarted = CountDownLatch(1)
                    val waiting = executor.submit<RenderSnapshot> {
                        waiterStarted.countDown()
                        transport.awaitNextSnapshot(afterSequence = 0, timeout = Duration.ofSeconds(5))
                    }
                    assertTrue(waiterStarted.await(1, TimeUnit.SECONDS))
                    assertFailsWith<TimeoutException> { waiting.get(50, TimeUnit.MILLISECONDS) }

                    server.send(snapshot(sequence = 1, tick = 10))
                    server.send(snapshot(sequence = 2, tick = 20))
                    server.send(snapshot(sequence = 3, tick = 30))

                    val awakened = waiting.get(1, TimeUnit.SECONDS)
                    assertTrue(awakened.sequence in 1..3)
                    assertEquals(3, awaitValue { transport.latestSnapshot()?.takeIf { it.sequence == 3L } }.sequence)
                    assertEquals(3, transport.awaitNextSnapshot(afterSequence = 0, timeout = Duration.ofSeconds(1)).sequence)
                }
            }
        } finally {
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(1, TimeUnit.SECONDS))
        }
    }

    @Test
    fun `close unblocks a pending snapshot wait with disconnected diagnostic`() {
        val executor = Executors.newSingleThreadExecutor()
        try {
            FakeServer().use { server ->
                RenderClientDemoTransport(server.port).use { transport ->
                    val waiterStarted = CountDownLatch(1)
                    val waiting = executor.submit<RenderSnapshot> {
                        waiterStarted.countDown()
                        transport.awaitNextSnapshot(afterSequence = 0, timeout = Duration.ofSeconds(5))
                    }
                    assertTrue(waiterStarted.await(1, TimeUnit.SECONDS))
                    assertFailsWith<TimeoutException> { waiting.get(50, TimeUnit.MILLISECONDS) }

                    transport.close()

                    val failure = assertFailsWith<ExecutionException> { waiting.get(1, TimeUnit.SECONDS) }
                    assertEquals("DISCONNECTED", (failure.cause as? DemoTransportException)?.code)
                }
            }
        } finally {
            executor.shutdownNow()
            assertTrue(executor.awaitTermination(1, TimeUnit.SECONDS))
        }
    }

    private fun snapshot(sequence: Long, tick: Long) = RenderSnapshot(
        sequence = sequence,
        tick = tick,
        systemId = "sol",
        worldPhase = RenderWorldPhase.PLANNING,
        ships = emptyList(),
        bodies = emptyList(),
    )

    private fun <T> awaitValue(read: () -> T?): T {
        // CI runners are slower than a dev box; a 1 s deadline produced flakes
        // on the demo transport while the transport itself was healthy.
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (System.nanoTime() < deadline) {
            read()?.let { return it }
            Thread.sleep(2)
        }
        error("Timed out waiting for socket message")
    }

    private class FakeServer : Closeable {
        private val socket = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
        private val connected = CountDownLatch(1)
        private val writerLock = Any()
        @Volatile
        private var writer: java.io.BufferedWriter? = null
        @Volatile
        private var clientSocket: Socket? = null

        val commands = ConcurrentLinkedQueue<RenderCommand>()
        @Volatile
        var onCommand: (RenderCommand) -> Unit = {}

        val port: Int
            get() = socket.localPort

        private val worker = thread(isDaemon = true, name = "demo-transport-test-server") {
            try {
                socket.accept().use { client ->
                    clientSocket = client
                    writer = client.getOutputStream().bufferedWriter(Charsets.UTF_8)
                    connected.countDown()
                    val reader = client.getInputStream().bufferedReader(Charsets.UTF_8)
                    while (true) {
                        val line = reader.readLine() ?: break
                        val command = RenderJson.decodeCommand(line)
                        commands += command
                        onCommand(command)
                    }
                }
            } catch (_: Exception) {
                // Closing the fake server is part of test cleanup.
            }
        }

        fun send(message: Any) {
            awaitConnected()
            val output = requireNotNull(writer)
            synchronized(writerLock) {
                output.write(RenderJson.encode(message))
                output.newLine()
                output.flush()
            }
        }

        fun disconnect() {
            awaitConnected()
            clientSocket?.close()
        }

        private fun awaitConnected() {
            check(connected.await(1, TimeUnit.SECONDS)) { "Client did not connect" }
        }

        override fun close() {
            runCatching { clientSocket?.close() }
            runCatching { socket.close() }
            worker.join(1_000)
        }
    }
}
