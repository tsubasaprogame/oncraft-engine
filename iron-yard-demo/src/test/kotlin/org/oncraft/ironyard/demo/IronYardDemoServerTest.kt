package org.oncraft.ironyard.demo

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.BindException
import java.net.ServerSocket
import java.net.Socket
import org.junit.jupiter.api.Test
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RENDER_SCHEMA_VERSION
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderSnapshot
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class IronYardDemoServerTest {
    @Test
    fun `json client receives an iron yard snapshot and an input ack`() {
        val simulation = IronYardDemoSimulation()
        IronYardDemoServer(port = 0, simulation = simulation).use { server ->
            server.start()
            Socket("127.0.0.1", server.localPort).use { socket ->
                socket.soTimeout = 5_000
                val reader = BufferedReader(
                    InputStreamReader(socket.getInputStream(), Charsets.UTF_8),
                )
                val first = readSnapshot(reader, minTick = 0L)
                assertEquals("iron-yard", first.systemId)
                assertNotNull(first.camera)
                val hud = assertNotNull(first.ironYardHud)
                assertEquals("menu", hud.state)
                assertEquals("shop", hud.mode)
                assertEquals(7, hud.selectedCar)

                val pick = RenderCommand(
                    schemaVersion = RENDER_SCHEMA_VERSION,
                    commandId = "iron-pick-3",
                    kind = RenderCommandKind.SET_IRON_YARD_INPUT,
                    ironYardAction = "pick",
                    ironYardValue = 3.0,
                )
                val output = socket.getOutputStream()
                output.write("${RenderJson.encode(pick)}\n".toByteArray(Charsets.UTF_8))
                output.flush()
                val ack = readAck(reader, "iron-pick-3")
                assertTrue(ack.accepted, "ack=$ack")

                repeat(4) { simulation.stepTick()?.let(server::publish) }
                val later = readSnapshot(reader, minTick = 1L)
                val laterHud = assertNotNull(later.ironYardHud)
                assertEquals(3, laterHud.selectedCar)
                assertEquals("Потяни за машину, чтобы повернуть", laterHud.note)

                val bad = RenderCommand(
                    schemaVersion = RENDER_SCHEMA_VERSION,
                    commandId = "iron-bad",
                    kind = RenderCommandKind.SET_IRON_YARD_INPUT,
                    ironYardAction = "bogus",
                )
                output.write("${RenderJson.encode(bad)}\n".toByteArray(Charsets.UTF_8))
                output.flush()
                val rejected = readAck(reader, "iron-bad")
                assertFalse(rejected.accepted)
                assertEquals("INVALID_INPUT", rejected.code)
            }
        }
    }

    @Test
    fun `unsupported commands are acknowledged as rejected`() {
        IronYardDemoSimulation().use { simulation ->
            IronYardDemoServer(port = 0, simulation = simulation).use { server ->
                server.start()
                Socket("127.0.0.1", server.localPort).use { socket ->
                    socket.soTimeout = 5_000
                    val reader = BufferedReader(
                        InputStreamReader(socket.getInputStream(), Charsets.UTF_8),
                    )
                    readSnapshot(reader, minTick = 0L)

                    val command = RenderCommand(
                        commandId = "space-command",
                        kind = RenderCommandKind.START_TURN,
                    )
                    val output = socket.getOutputStream()
                    output.write("${RenderJson.encode(command)}\n".toByteArray(Charsets.UTF_8))
                    output.flush()
                    val ack = readAck(reader, "space-command")
                    assertFalse(ack.accepted)
                    assertEquals("UNSUPPORTED_COMMAND", ack.code)
                }
            }
        }
    }

    @Test
    fun `start surfaces a bind failure when the loopback port is occupied`() {
        ServerSocket(0).use { blocker ->
            IronYardDemoSimulation().use { simulation ->
                IronYardDemoServer(port = blocker.localPort, simulation = simulation).use { server ->
                    assertFailsWith<BindException> { server.start() }
                }
            }
        }
    }

    private fun readSnapshot(reader: BufferedReader, minTick: Long): RenderSnapshot {
        while (true) {
            val line = reader.readLine() ?: error("server closed before snapshot tick >= $minTick")
            when (val message = RenderJson.decodeServerMessage(line)) {
                is RenderSnapshot -> if (message.tick >= minTick) return message
                else -> Unit
            }
        }
    }

    private fun readAck(reader: BufferedReader, commandId: String): CommandAck {
        while (true) {
            val line = reader.readLine() ?: error("server closed before ack $commandId")
            when (val message = RenderJson.decodeServerMessage(line)) {
                is CommandAck -> if (message.commandId == commandId) return message
                else -> Unit
            }
        }
    }
}
