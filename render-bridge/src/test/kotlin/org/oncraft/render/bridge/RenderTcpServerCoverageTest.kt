package org.oncraft.render.bridge

import org.junit.jupiter.api.Test
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderProtocolError
import org.oncraft.render.api.RenderShip
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderSnapshotDelta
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
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Exercises transport branches that the happy-path binary/dual tests do not
 * reach: constructor guards, protocol fallback, decode errors, handler
 * failures, delta encoding and hello placeholder logging.
 */
class RenderTcpServerCoverageTest {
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

    private fun readJsonLine(input: InputStream): ByteArray {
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

    @Test
    fun `constructor rejects invalid retention and grace`() {
        assertFailsWith<IllegalArgumentException> {
            RenderTcpServer(port = 0, onCommand = { _: RenderCommand -> null }, disconnectedAckRetention = 0)
        }
        assertFailsWith<IllegalArgumentException> {
            RenderTcpServer(
                port = 0,
                onCommand = { _: RenderCommand -> null },
                disconnectedAckRetention = 256,
                dualHandshakeGraceMs = -1,
            )
        }
    }

    @Test
    fun `stats are null before and after an idle server`() {
        val server = RenderTcpServer(0, { null })
        try {
            assertNull(server.activeConnectionStats())
            assertNull(server.lastConnectionStats())
        } finally {
            server.close()
        }
    }

    @Test
    fun `protocol parser accepts mixed case aliases`() {
        assertEquals(RenderProtocolMode.JSON, RenderProtocolMode.parse(" JSON-LINES "))
        assertEquals(RenderProtocolMode.BINARY, RenderProtocolMode.parse(" V2 "))
        assertEquals(RenderProtocolMode.DUAL, RenderProtocolMode.parse(" Auto "))
    }

    @Test
    fun `dual mode falls back to json when the client stays silent`() {
        val server = RenderTcpServer(
            port = 0,
            onCommand = { null },
            disconnectedAckRetention = 256,
            protocolMode = RenderProtocolMode.DUAL,
            dualHandshakeGraceMs = 50,
        )
        server.start()
        try {
            server.publish(snapshot(5))
            connect(server.localPort).use { socket ->
                val line = readJsonLine(socket.getInputStream())
                assertEquals('{'.code.toByte(), line.first())
                val decoded = assertNotNull(
                    RenderJson.decodeServerMessage(line.toString(Charsets.UTF_8)) as? RenderSnapshot,
                )
                assertEquals(5, decoded.sequence)
                assertTrue(await { server.activeConnectionStats()?.protocol == "json" })
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `json decode error is reported and counted`() {
        val server = RenderTcpServer(0, { null })
        server.start()
        try {
            connect(server.localPort).use { socket ->
                socket.getOutputStream().write("{not-json}\n".toByteArray())
                socket.getOutputStream().flush()
                val error = assertNotNull(
                    RenderJson.decodeServerMessage(
                        readJsonLine(socket.getInputStream()).toString(Charsets.UTF_8),
                    ) as? RenderProtocolError,
                )
                assertEquals("INVALID_MESSAGE", error.code)
                assertTrue(await { server.activeConnectionStats()?.decodeErrors == 1L })
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `binary command handler failure is reported and counted`() {
        val server = RenderTcpServer(
            port = 0,
            onCommand = { error("handler exploded") },
            disconnectedAckRetention = 256,
            protocolMode = RenderProtocolMode.BINARY,
        )
        server.start()
        try {
            connect(server.localPort).use { socket ->
                val command = RenderCommand(commandId = "boom", kind = RenderCommandKind.START_TURN)
                socket.getOutputStream().write(
                    RenderBinaryFrame.encode(RenderBinaryCodec.commandEnvelope(command).toByteArray()),
                )
                socket.getOutputStream().flush()

                val error = assertNotNull(
                    RenderBinaryCodec.decodeServerMessage(readEnvelope(socket.getInputStream())) as? RenderProtocolError,
                )
                assertEquals("INVALID_MESSAGE", error.code)
                assertTrue(error.message.contains("handler exploded"))
                assertTrue(await { server.activeConnectionStats()?.decodeErrors == 1L })
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `delta enabled writes snapshot deltas and counts them`() {
        val server = RenderTcpServer(
            port = 0,
            onCommand = { null },
            disconnectedAckRetention = 256,
            deltaEnabled = true,
        )
        server.start()
        try {
            server.publish(snapshot(10))
            connect(server.localPort).use { socket ->
                val first = assertNotNull(
                    RenderJson.decodeServerMessage(
                        readJsonLine(socket.getInputStream()).toString(Charsets.UTF_8),
                    ) as? RenderSnapshot,
                )
                assertEquals(10, first.sequence)

                server.publish(snapshot(11))
                val delta = assertNotNull(
                    RenderJson.decodeServerMessage(
                        readJsonLine(socket.getInputStream()).toString(Charsets.UTF_8),
                    ) as? RenderSnapshotDelta,
                )
                assertEquals(11, delta.sequence)
                assertEquals(10, delta.baseSequence)
                assertTrue(await { server.activeConnectionStats()?.lastMessageType == "SNAPSHOT_DELTA" })
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `hello with empty client and capabilities logs placeholders`() {
        val logs = mutableListOf<String>()
        val server = RenderTcpServer(
            port = 0,
            onCommand = { null },
            disconnectedAckRetention = 256,
            protocolMode = RenderProtocolMode.BINARY,
            statsSink = { logs += it },
        )
        server.start()
        try {
            connect(server.localPort).use { socket ->
                socket.getOutputStream().write(
                    RenderBinaryFrame.encode(
                        RenderBinaryCodec.helloEnvelope(
                            RenderHello(protocolVersion = 2, capabilities = emptyList(), client = ""),
                        ).toByteArray(),
                    ),
                )
                socket.getOutputStream().flush()

                assertTrue(await { server.activeConnectionStats()?.lastMessageType == "HELLO" })
                assertTrue(await { logs.any { it.contains("capabilities=<none>") && it.contains("client=<unknown>") } })
            }
        } finally {
            server.close()
        }
    }
}
