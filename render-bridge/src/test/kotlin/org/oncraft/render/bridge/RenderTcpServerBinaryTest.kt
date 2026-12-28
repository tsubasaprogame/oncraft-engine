package org.oncraft.render.bridge

import org.junit.jupiter.api.Test
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderShip
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase
import org.oncraft.render.protocol.v2.RenderBinaryCodec
import org.oncraft.render.protocol.v2.RenderBinaryFrame
import org.oncraft.render.protocol.v2.RenderHello
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.InetAddress
import java.net.Socket
import java.time.Duration
import java.time.Instant
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RenderTcpServerBinaryTest {
    private fun snapshot(sequence: Long): RenderSnapshot = RenderSnapshot(
        sequence = sequence,
        tick = sequence,
        systemId = "sol",
        worldPhase = RenderWorldPhase.PLANNING,
        ships = listOf(
            RenderShip("player", true, RenderPoint(1f, 2f), 0.0, 0.0, 100, 100, 0, 0, "scout"),
        ),
        bodies = emptyList(),
    )

    private fun await(timeout: Duration = Duration.ofSeconds(3), condition: () -> Boolean): Boolean {
        val deadline = Instant.now().plus(timeout)
        while (Instant.now().isBefore(deadline)) {
            if (condition()) return true
            Thread.sleep(5)
        }
        return condition()
    }

    private fun connect(port: Int): Socket =
        Socket(InetAddress.getLoopbackAddress(), port).apply { soTimeout = 5_000 }

    private fun readJsonBytes(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        while (true) {
            val next = input.read()
            if (next < 0 || next == '\n'.code) break
            out.write(next)
        }
        return out.toByteArray()
    }

    private fun readEnvelope(input: InputStream) =
        RenderBinaryCodec.decodeEnvelope(
            RenderBinaryFrame.read(input) ?: error("connection ended before a frame"),
        )

    private fun sendCommand(socket: Socket, command: RenderCommand) {
        socket.getOutputStream().write(
            RenderBinaryFrame.encode(RenderBinaryCodec.commandEnvelope(command).toByteArray()),
        )
        socket.getOutputStream().flush()
    }

    @Test
    fun `json mode writes exactly the v1 JSON Lines bytes`() {
        val server = RenderTcpServer(0, { null })
        server.start()
        try {
            server.publish(snapshot(1))
            connect(server.localPort).use { socket ->
                val bytes = readJsonBytes(socket.getInputStream())
                assertEquals('{'.code.toByte(), bytes.first())
                assertEquals(RenderJson.encode(snapshot(1)), bytes.toString(Charsets.UTF_8))
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `binary mode sends frames and accepts command frames`() {
        val received = mutableListOf<RenderCommand>()
        val server = RenderTcpServer(
            port = 0,
            onCommand = { command ->
                received += command
                CommandAck(commandId = command.commandId, accepted = true)
            },
            disconnectedAckRetention = 256,
            protocolMode = RenderProtocolMode.BINARY,
        )
        server.start()
        try {
            server.publish(snapshot(1))
            connect(server.localPort).use { socket ->
                val snapshots = readEnvelope(socket.getInputStream())
                val sent = assertNotNull(
                    RenderBinaryCodec.decodeServerMessage(snapshots) as? RenderSnapshot,
                )
                assertEquals(1, sent.sequence)

                sendCommand(
                    socket,
                    RenderCommand(commandId = "c1", kind = RenderCommandKind.START_TURN),
                )
                val ack = assertNotNull(
                    RenderBinaryCodec.decodeServerMessage(readEnvelope(socket.getInputStream())) as? CommandAck,
                )
                assertEquals("c1", ack.commandId)
                assertTrue(ack.accepted)
                assertEquals(listOf("c1"), received.map { it.commandId })

                assertTrue(
                    await { server.activeConnectionStats()?.messagesIn == 1L },
                    "messagesIn must be counted",
                )
                // Counters are bumped after the socket flush, so the client can
                // observe the ack before the writer records it. Wait for both
                // outbound messages before asserting the snapshot.
                assertTrue(
                    await { (server.activeConnectionStats()?.messagesOut ?: 0) >= 2L },
                    "messagesOut must include the snapshot and the ack",
                )
                val stats = assertNotNull(server.activeConnectionStats())
                assertEquals("binary", stats.protocol)
                assertEquals("binary", stats.configuredProtocol)
                assertTrue(stats.messagesOut >= 2)
                assertTrue(stats.bytesIn > 0)
                assertTrue(stats.bytesOut > 0)
                assertEquals(0, stats.decodeErrors)
                assertEquals(0, stats.encodeErrors)
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `dual mode keeps a JSON client on JSON`() {
        val server = RenderTcpServer(
            port = 0,
            onCommand = { command -> CommandAck(commandId = command.commandId, accepted = true) },
            disconnectedAckRetention = 256,
            protocolMode = RenderProtocolMode.DUAL,
            dualHandshakeGraceMs = 250,
        )
        server.start()
        try {
            connect(server.localPort).use { socket ->
                socket.getOutputStream().write(
                    (RenderJson.encode(
                        RenderCommand(commandId = "json-1", kind = RenderCommandKind.START_TURN),
                    ) + "\n").toByteArray(),
                )
                socket.getOutputStream().flush()

                server.publish(snapshot(2))
                // Outbound acks are prioritised, so the ack and snapshot can
                // arrive in either order. Both must be JSON Lines.
                val lines = listOf(
                    readJsonBytes(socket.getInputStream()),
                    readJsonBytes(socket.getInputStream()),
                )
                assertTrue(lines.all { it.first() == '{'.code.toByte() }, "JSON client must not see binary")
                val messages = lines.map {
                    RenderJson.decodeServerMessage(it.toString(Charsets.UTF_8))
                }
                assertEquals(
                    2,
                    assertNotNull(messages.filterIsInstance<RenderSnapshot>().single()).sequence,
                )
                assertNotNull(messages.filterIsInstance<CommandAck>().single())

                assertTrue(await { server.activeConnectionStats()?.protocol == "json" })
                assertEquals(1, server.activeConnectionStats()?.messagesIn)
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `dual mode switches to binary after hello and never leaks binary to json`() {
        val server = RenderTcpServer(
            port = 0,
            onCommand = { null },
            disconnectedAckRetention = 256,
            protocolMode = RenderProtocolMode.DUAL,
            dualHandshakeGraceMs = 1_000,
        )
        server.start()
        try {
            connect(server.localPort).use { socket ->
                socket.getOutputStream().write(
                    RenderBinaryFrame.encode(
                        RenderBinaryCodec.helloEnvelope(
                            RenderHello(
                                protocolVersion = 2,
                                capabilities = listOf("binary", "snapshot-delta"),
                                client = "test",
                            ),
                        ).toByteArray(),
                    ),
                )
                socket.getOutputStream().flush()

                assertTrue(await { server.activeConnectionStats()?.protocol == "binary" })
                assertTrue(await { server.activeConnectionStats()?.messagesIn == 1L })
                assertEquals("HELLO", server.activeConnectionStats()?.lastMessageType)

                server.publish(snapshot(3))
                val envelope = readEnvelope(socket.getInputStream())
                assertEquals(3, assertNotNull(
                    RenderBinaryCodec.decodeServerMessage(envelope) as? RenderSnapshot,
                ).sequence)

                val stats = assertNotNull(server.activeConnectionStats())
                assertEquals("binary", stats.protocol)
                assertEquals(1, stats.messagesIn)
                assertEquals("SNAPSHOT", stats.lastMessageType)
                assertEquals(1, stats.messagesOut)
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `connection stats are retained after disconnect`() {
        val logs = java.util.concurrent.CopyOnWriteArrayList<String>()
        val server = RenderTcpServer(
            port = 0,
            onCommand = { command -> CommandAck(commandId = command.commandId, accepted = true) },
            disconnectedAckRetention = 256,
            protocolMode = RenderProtocolMode.JSON,
            statsSink = { logs += it },
        )
        server.start()
        try {
            connect(server.localPort).use { socket ->
                socket.getOutputStream().write(
                    (RenderJson.encode(
                        RenderCommand(commandId = "stats-1", kind = RenderCommandKind.START_TURN),
                    ) + "\n").toByteArray(),
                )
                socket.getOutputStream().flush()
                readJsonBytes(socket.getInputStream()) // ack
                // The writer records counters after flushing; wait for the
                // acknowledgement counter before closing the socket so the
                // disconnect snapshot cannot race the writer thread.
                assertTrue(await { server.activeConnectionStats()?.messagesOut == 1L })
            }

            assertTrue(await { server.lastConnectionStats() != null })
            assertTrue(await { logs.any { it.contains("client disconnected") && it.contains("messagesIn=1") } })
            val stats = assertNotNull(server.lastConnectionStats())
            assertEquals("json", stats.protocol)
            assertEquals(1, stats.messagesIn)
            assertEquals(1, stats.messagesOut)
            assertEquals("COMMAND_ACK", stats.lastMessageType)
            assertTrue(logs.any { it.contains("client disconnected") && it.contains("messagesIn=1") })
        } finally {
            server.close()
        }
    }

    @Test
    fun `binary envelope errors are reported as frames and the connection stays usable`() {
        val server = RenderTcpServer(
            port = 0,
            onCommand = { command -> CommandAck(commandId = command.commandId, accepted = true) },
            disconnectedAckRetention = 256,
            protocolMode = RenderProtocolMode.BINARY,
        )
        server.start()
        try {
            connect(server.localPort).use { socket ->
                fun send(payload: ByteArray) {
                    socket.getOutputStream().write(RenderBinaryFrame.encode(payload))
                    socket.getOutputStream().flush()
                }

                // A valid frame with a non-protobuf payload.
                send(byteArrayOf(0x7F, 0x7F, 0x7F))
                val invalidPayload = assertNotNull(
                    RenderBinaryCodec.decodeServerMessage(readEnvelope(socket.getInputStream())) as? org.oncraft.render.api.RenderProtocolError,
                )
                assertEquals("INVALID_MESSAGE", invalidPayload.code)

                // A valid envelope with no oneof payload.
                send(
                    org.oncraft.render.schema.v2.RenderEnvelope.newBuilder()
                        .setSchemaVersion(2)
                        .build()
                        .toByteArray(),
                )
                val empty = assertNotNull(
                    RenderBinaryCodec.decodeServerMessage(readEnvelope(socket.getInputStream())) as? org.oncraft.render.api.RenderProtocolError,
                )
                assertEquals("INVALID_MESSAGE", empty.code)

                // A server-only message sent by a client.
                send(RenderBinaryCodec.snapshotEnvelope(snapshot(1)).toByteArray())
                val wrongDirection = assertNotNull(
                    RenderBinaryCodec.decodeServerMessage(readEnvelope(socket.getInputStream())) as? org.oncraft.render.api.RenderProtocolError,
                )
                assertTrue(wrongDirection.message.contains("SNAPSHOT"))

                // The stream is still aligned: a command is answered normally.
                sendCommand(
                    socket,
                    RenderCommand(commandId = "still-alive", kind = RenderCommandKind.START_TURN),
                )
                val ack = assertNotNull(
                    RenderBinaryCodec.decodeServerMessage(readEnvelope(socket.getInputStream())) as? CommandAck,
                )
                assertEquals("still-alive", ack.commandId)
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `dual mode handles a client that closes before speaking`() {
        val server = RenderTcpServer(
            port = 0,
            onCommand = { null },
            disconnectedAckRetention = 256,
            protocolMode = RenderProtocolMode.DUAL,
            dualHandshakeGraceMs = 50,
        )
        server.start()
        try {
            connect(server.localPort).use { }
            assertTrue(await { server.lastConnectionStats() != null })
            val stats = assertNotNull(server.lastConnectionStats())
            assertEquals("undecided", stats.protocol)
            assertEquals(0, stats.messagesIn)
            assertEquals(0, stats.messagesOut)
        } finally {
            server.close()
        }
    }

    @Test
    fun `malformed binary frame is rejected without spreading to the next connection`() {
        val server = RenderTcpServer(
            0,
            { null },
            disconnectedAckRetention = 256,
            protocolMode = RenderProtocolMode.BINARY,
        )
        server.start()
        try {
            connect(server.localPort).use { socket ->
                socket.getOutputStream().write(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8))
                socket.getOutputStream().flush()
                Thread.sleep(100)
            }
            assertTrue(await { (server.lastConnectionStats()?.decodeErrors ?: 0) > 0 })

            connect(server.localPort).use { socket ->
                server.publish(snapshot(4))
                val envelope = readEnvelope(socket.getInputStream())
                assertEquals(4, assertNotNull(
                    RenderBinaryCodec.decodeServerMessage(envelope) as? RenderSnapshot,
                ).sequence)
            }
        } finally {
            server.close()
        }
    }
}
