package org.oncraft.fps.demo

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.BindException
import java.net.ServerSocket
import java.net.Socket
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import org.oncraft.physics.jolt.JoltRuntime
import org.oncraft.fps.FpsWorld
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RENDER_SCHEMA_VERSION
import org.oncraft.render.api.RenderCameraMode
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderSnapshot
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class FpsDemoServerTest {
    private fun assumeJolt() {
        val availability = JoltRuntime.availability()
        Assumptions.assumeTrue(
            availability.available,
            "Jolt Physics is unavailable: ${availability.reason}",
        )
    }

    @Test
    fun `json client receives a first-person snapshot and an fps input ack`() {
        assumeJolt()
        FpsDemoSimulation().use { simulation ->
            FpsDemoServer(port = 0, simulation = simulation).use { server ->
                server.start()
                Socket("127.0.0.1", server.localPort).use { socket ->
                    socket.soTimeout = 5_000
                    val reader = BufferedReader(
                        InputStreamReader(socket.getInputStream(), Charsets.UTF_8),
                    )
                    val first = readSnapshot(reader, minTick = 0L)
                    assertEquals("fps-demo", first.systemId)
                    val camera = assertNotNull(first.camera)
                    assertEquals(RenderCameraMode.FIRST_PERSON, camera.mode)
                    val eye = assertNotNull(camera.eyePosition)
                    assertTrue(first.entities.any { it.id == "floor" })
                    assertTrue(first.entities.any { it.id == "target-1" })

                    val command = RenderCommand(
                        schemaVersion = RENDER_SCHEMA_VERSION,
                        commandId = "fps-input-1",
                        kind = RenderCommandKind.SET_FPS_INPUT,
                        moveZ = 1.0,
                        fire = true,
                    )
                    val output = socket.getOutputStream()
                    output.write("${RenderJson.encode(command)}\n".toByteArray(Charsets.UTF_8))
                    output.flush()

                    val ack = readAck(reader, "fps-input-1")
                    assertTrue(ack.accepted, "ack=$ack")

                    repeat(120) {
                        simulation.stepTick()?.let(server::publish)
                    }

                    val later = readSnapshot(reader, minTick = 120L)
                    val laterCamera = assertNotNull(later.camera)
                    val laterEye = assertNotNull(laterCamera.eyePosition)
                    assertTrue(
                        laterEye.z > eye.z + 1.0,
                        "player moved: ${eye.z} -> ${laterEye.z}",
                    )
                    assertTrue(
                        simulation.currentSnapshot().targets
                            .first { it.id == "target-1" }
                            .health < FpsWorld.TARGET_HEALTH,
                        "the first shot should damage target-1",
                    )
                }
            }
        }
    }

    @Test
    fun `unsupported commands are acknowledged as rejected`() {
        assumeJolt()
        FpsDemoSimulation().use { simulation ->
            FpsDemoServer(port = 0, simulation = simulation).use { server ->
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
                    assertEquals(false, ack.accepted)
                    assertEquals("UNSUPPORTED_COMMAND", ack.code)
                }
            }
        }
    }

    @Test
    fun `start surfaces a bind failure when the loopback port is occupied`() {
        assumeJolt()
        ServerSocket(0).use { blocker ->
            FpsDemoSimulation().use { simulation ->
                FpsDemoServer(port = blocker.localPort, simulation = simulation).use { server ->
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
