package org.oncraft.render.bridge

import org.junit.jupiter.api.Test
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderProtocolError
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.Socket
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RenderTcpServerTest {
    @Test
    fun `malformed input and unknown type get protocol errors without stopping server`() {
        // Arrange
        val gate = CommandGate()
        val server = RenderTcpServer(0, gate::submit)
        server.start()
        try {
            connect(server.localPort).use { client ->
                // Act
                client.output.write("{broken\n")
                val malformed = RenderJson.decodeServerMessage(client.reader.readLine())
                client.output.write("{\"type\":\"SOMETHING_NEW\"}\n")
                val unknown = RenderJson.decodeServerMessage(client.reader.readLine())
                val command = RenderCommand(schemaVersion = 99, commandId = "old", kind = RenderCommandKind.START_TURN)
                client.output.write(RenderJson.encode(command) + "\n")
                val incompatible = RenderJson.decodeServerMessage(client.reader.readLine())

                // Assert
                assertIs<RenderProtocolError>(malformed)
                assertIs<RenderProtocolError>(unknown)
                val ack = assertIs<CommandAck>(incompatible)
                assertEquals("INCOMPATIBLE_SCHEMA", ack.code)
            }
            connect(server.localPort).use { client ->
                client.output.write(RenderJson.encode(RenderCommand(commandId = "alive", kind = RenderCommandKind.START_TURN)) + "\n")
                assertTrue(client.socket.isConnected)
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `oversized line closes only its connection`() {
        // Arrange
        val server = RenderTcpServer(0) { null }
        server.start()
        try {
            connect(server.localPort).use { client ->
                // Act
                client.output.write("x".repeat(org.oncraft.render.api.DEFAULT_RENDER_LINE_LIMIT + 1) + "\n")

                // Assert
                assertEquals(null, client.reader.readLine())
            }
            connect(server.localPort).use { client ->
                server.publish(snapshot(7))
                val message = RenderJson.decodeServerMessage(client.reader.readLine())
                assertEquals(7, assertIs<RenderSnapshot>(message).sequence)
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `reconnect receives newest full snapshot once`() {
        // Arrange
        val server = RenderTcpServer(0) { null }
        server.start()
        try {
            server.publish(snapshot(1))
            connect(server.localPort).use { first ->
                // Act
                val initial = RenderJson.decodeServerMessage(first.reader.readLine())
                server.publish(snapshot(2))
                val latest = RenderJson.decodeServerMessage(first.reader.readLine())

                // Assert
                assertEquals(1, assertIs<RenderSnapshot>(initial).sequence)
                assertEquals(2, assertIs<RenderSnapshot>(latest).sequence)
            }
            server.publish(snapshot(3))
            connect(server.localPort).use { reconnected ->
                val restored = assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(reconnected.reader.readLine()))
                assertEquals(3, restored.sequence)
                assertEquals(listOf("player"), restored.ships.map { it.id })
                reconnected.socket.soTimeout = 200
                val duplicate = runCatching { reconnected.reader.readLine() }.getOrNull()
                assertEquals(null, duplicate)
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `lifecycle guards and acknowledgements without a client are safe`() {
        // Arrange
        val server = RenderTcpServer(0) { null }

        // Act / Assert
        assertEquals(0, server.localPort)
        server.sendAck(CommandAck(commandId = "nobody", accepted = true))
        server.start()
        try {
            assertFailsWith<IllegalStateException> { server.start() }
        } finally {
            server.close()
        }
        server.close()
    }

    @Test
    fun `new client replaces the active one and receives acknowledgements`() {
        // Arrange
        val server = RenderTcpServer(0) { null }
        server.start()
        try {
            server.publish(snapshot(4))
            connect(server.localPort).use { first ->
                assertEquals(4, assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(first.reader.readLine())).sequence)

                // Act
                connect(server.localPort).use { replacement ->
                    val restored = RenderJson.decodeServerMessage(replacement.reader.readLine())
                    server.sendAck(CommandAck(commandId = "connected", accepted = true))
                    val ack = RenderJson.decodeServerMessage(replacement.reader.readLine())

                    // Assert
                    assertEquals(4, assertIs<RenderSnapshot>(restored).sequence)
                    assertEquals("connected", assertIs<CommandAck>(ack).commandId)
                }
                assertEquals(null, first.reader.readLine())
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `multi client mode keeps both connections and personalizes snapshots and acknowledgements`() {
        val connected = java.util.concurrent.CopyOnWriteArrayList<Long>()
        val server = RenderTcpServer(
            port = 0,
            onCommand = { null },
            multiClient = true,
            onClientConnected = connected::add,
            snapshotForClient = { snapshot, clientId -> snapshot.copy(systemId = "client-$clientId") },
        )
        server.start()
        try {
            server.publish(snapshot(1))
            connect(server.localPort).use { first ->
                connect(server.localPort).use { second ->
                    assertEquals("client-1", assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(first.reader.readLine())).systemId)
                    assertEquals("client-2", assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(second.reader.readLine())).systemId)
                    assertEquals(2, connected.size)

                    server.publish(snapshot(2))
                    assertEquals(2, assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(first.reader.readLine())).sequence)
                    assertEquals(2, assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(second.reader.readLine())).sequence)

                    server.sendAck(connected[1], CommandAck(commandId = "second-only", accepted = true))
                    assertEquals("second-only", assertIs<CommandAck>(RenderJson.decodeServerMessage(second.reader.readLine())).commandId)
                    first.socket.soTimeout = 200
                    assertEquals(null, runCatching { first.reader.readLine() }.getOrNull())
                }
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `targeted operations preserve legacy behavior and tolerate missing multi client recipients`() {
        val legacy = RenderTcpServer(0) { null }
        legacy.publish(1L)
        legacy.sendAck(1L, CommandAck(commandId = "legacy-target", accepted = true))
        legacy.start()
        try {
            connect(legacy.localPort).use { client ->
                val ack = assertIs<CommandAck>(RenderJson.decodeServerMessage(client.reader.readLine()))
                assertEquals("legacy-target", ack.commandId)
            }
        } finally {
            legacy.close()
        }

        val server = RenderTcpServer(
            port = 0,
            onCommand = { null },
            multiClient = true,
        )
        server.publish(1L)
        server.sendAck(1L, CommandAck(commandId = "nobody", accepted = true))
        server.sendError(RenderProtocolError(code = "offline", message = "No clients"))
        server.start()
        try {
            server.publish(snapshot(3))
            server.publish(99L)
            server.sendAck(99L, CommandAck(commandId = "unknown", accepted = true))
            connect(server.localPort).use { client ->
                assertEquals(3, assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(client.reader.readLine())).sequence)
                server.sendError(RenderProtocolError(code = "refresh", message = "Refresh failed"))
                val error = assertIs<RenderProtocolError>(RenderJson.decodeServerMessage(client.reader.readLine()))
                assertEquals("refresh", error.code)
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `closing the server also closes the active client`() {
        // Arrange
        val server = RenderTcpServer(0) { null }
        server.start()
        server.publish(snapshot(8))
        connect(server.localPort).use { client ->
            assertIs<RenderSnapshot>(RenderJson.decodeServerMessage(client.reader.readLine()))

            // Act
            server.close()

            // Assert
            assertEquals(null, client.reader.readLine())
        }
    }

    @Test
    fun `disconnected acknowledgements retain newest bounded window`() {
        val server = RenderTcpServer(0, { null }, disconnectedAckRetention = 2)
        server.start()
        try {
            listOf("first", "second", "third").forEach {
                server.sendAck(CommandAck(commandId = it, accepted = true))
            }

            connect(server.localPort).use { client ->
                assertEquals(
                    "second",
                    assertIs<CommandAck>(RenderJson.decodeServerMessage(client.reader.readLine())).commandId,
                )
                assertEquals(
                    "third",
                    assertIs<CommandAck>(RenderJson.decodeServerMessage(client.reader.readLine())).commandId,
                )
                client.socket.soTimeout = 200
                assertEquals(null, runCatching { client.reader.readLine() }.getOrNull())
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `idle writer blocks until work instead of polling`() {
        val server = RenderTcpServer(0) { null }
        server.start()
        try {
            connect(server.localPort).use {
                assertEquals(Thread.State.WAITING, awaitWriterState())
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `transport diagnostics report unexpected failures only`() {
        val messages = mutableListOf<String>()

        logUnexpectedTransportFailure("reader", IllegalStateException("boom"), messages::add)
        logUnexpectedTransportFailure("writer", java.net.SocketException("closed"), messages::add)

        assertEquals(listOf("Render TCP reader failed: boom"), messages)
    }

    private fun awaitWriterState(): Thread.State {
        val deadline = System.nanoTime() + 2_000_000_000L
        var observed: Thread.State? = null
        while (System.nanoTime() < deadline) {
            val state = Thread.getAllStackTraces().keys
                .firstOrNull { it.name == "render-tcp-writer" }
                ?.state
            if (state == Thread.State.WAITING) return state
            observed = state
            Thread.sleep(5)
        }
        error("Writer did not block; last state=$observed")
    }

    private fun snapshot(sequence: Long): RenderSnapshot {
        val player = org.oncraft.render.api.RenderShip(
            "player", true, org.oncraft.render.api.RenderPoint(1f, 2f),
            0.0, 0.0, 100, 100, 0, 0, "scout", emptyList(),
        )
        return RenderSnapshot(
            sequence = sequence,
            tick = sequence,
            systemId = "sol",
            worldPhase = RenderWorldPhase.PLANNING,
            ships = listOf(player),
            bodies = emptyList(),
        )
    }

    private fun connect(port: Int): TestClient {
        val socket = Socket(java.net.InetAddress.getLoopbackAddress(), port)
        socket.soTimeout = 5_000
        return TestClient(socket)
    }

    private class TestClient(val socket: Socket) : AutoCloseable {
        val output = TestOutput(socket.getOutputStream())
        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))

        override fun close() = socket.close()
    }

    private class TestOutput(private val output: OutputStream) {
        fun write(value: String) {
            output.write(value.toByteArray(Charsets.UTF_8))
            output.flush()
        }
    }
}
