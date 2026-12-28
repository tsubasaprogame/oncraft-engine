package org.oncraft.destruction.demo

import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import org.oncraft.physics.jolt.JoltRuntime
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RENDER_SCHEMA_VERSION
import org.oncraft.render.api.RenderCameraMode
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderSnapshot
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Socket
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DestructionDemoServerTest {

    @Test
    fun `fake tcp client receives the initial destruction snapshot`() {
        assumeJolt()
        DestructionDemoSimulation().use { simulation ->
            val connected = java.util.concurrent.CountDownLatch(1)
            DestructionDemoServer(port = 0, simulation = simulation, onClientConnected = { connected.countDown() }).use { server ->
                server.start()
                Socket("127.0.0.1", server.localPort).use { socket ->
                    assertTrue(connected.await(5, java.util.concurrent.TimeUnit.SECONDS), "server did not accept client")
                    socket.soTimeout = 5_000
                    val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                    val snapshot = readSnapshot(reader)

                    assertEquals(DestructionDemoScene.SYSTEM_ID, snapshot.systemId)
                    assertEquals(0L, snapshot.tick)
                    assertEquals(EXPECTED_IDS, snapshot.entities.map { it.id })

                    val camera = assertNotNull(snapshot.camera)
                    assertEquals(RenderCameraMode.CHASE, camera.mode)
                    assertEquals(DestructionDemoScene.CHASSIS_ENTITY_ID, camera.targetId)
                    assertTrue(snapshot.entities.count { it.id.startsWith(DestructionDemoScene.PART_ID_PREFIX) } == 10)

                    val command = RenderCommand(
                        schemaVersion = RENDER_SCHEMA_VERSION,
                        commandId = "destruction-input-1",
                        kind = RenderCommandKind.SET_VEHICLE_INPUT,
                        throttle = 1.0,
                    )
                    val output = socket.getOutputStream()
                    output.write("${RenderJson.encode(command)}\n".toByteArray(Charsets.UTF_8))
                    output.flush()

                    val ack = readAck(reader, "destruction-input-1")
                    assertEquals(false, ack.accepted)
                    assertEquals("UNSUPPORTED_COMMAND", ack.code)
                }
            }
        }
    }

    private fun readSnapshot(reader: BufferedReader): RenderSnapshot {
        while (true) {
            val line = reader.readLine() ?: error("server closed before the initial snapshot")
            when (val message = RenderJson.decodeServerMessage(line)) {
                is RenderSnapshot -> return message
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

    private fun assumeJolt() {
        val availability = JoltRuntime.availability()
        Assumptions.assumeTrue(
            availability.available,
            "Jolt Physics is unavailable: ${availability.reason}",
        )
    }

    private companion object {
        val EXPECTED_IDS = listOf(
            "base",
            "part-bumper-front",
            "part-bumper-rear",
            "part-chassis",
            "part-door-left",
            "part-door-right",
            "part-engine",
            "part-glass",
            "part-hood",
            "part-wheel-front-left",
            "part-wheel-front-right",
        )
    }
}
