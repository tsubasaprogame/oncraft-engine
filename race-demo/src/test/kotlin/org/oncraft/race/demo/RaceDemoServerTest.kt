package org.oncraft.race.demo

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
import java.net.BindException
import java.net.ServerSocket
import java.net.Socket
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RaceDemoServerTest {

    @Test
    fun `json client receives a snapshot and a vehicle input ack and sees the car move`() {
        assumeJolt()
        RaceDemoSimulation().use { simulation ->
            RaceDemoServer(port = 0, simulation = simulation).use { server ->
                server.start()
                Socket("127.0.0.1", server.localPort).use { socket ->
                    socket.soTimeout = 5_000
                    val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                    val first = readSnapshot(reader, minTick = 0L)

                    assertEquals(RaceScene.SYSTEM_ID, first.systemId)
                    val camera = assertNotNull(first.camera)
                    assertEquals(RenderCameraMode.CHASE, camera.mode)
                    assertEquals(RaceScene.CAR_ID, camera.targetId)
                    val firstCar = assertNotNull(first.entities.find { it.id == RaceScene.CAR_ID })
                    assertTrue(first.entities.any { it.id == "ground" })
                    assertTrue(first.entities.any { it.id == "wall-east" })

                    val command = RenderCommand(
                        schemaVersion = RENDER_SCHEMA_VERSION,
                        commandId = "race-input-1",
                        kind = RenderCommandKind.SET_VEHICLE_INPUT,
                        throttle = 1.0,
                        steer = 0.0,
                    )
                    val output = socket.getOutputStream()
                    output.write("${RenderJson.encode(command)}\n".toByteArray(Charsets.UTF_8))
                    output.flush()

                    val ack = readAck(reader, "race-input-1")
                    assertTrue(ack.accepted, "ack=$ack")

                    var lastPublished: RenderSnapshot? = null
                    repeat(120) {
                        simulation.stepTick()?.let { snapshot ->
                            server.publish(snapshot)
                            lastPublished = snapshot
                        }
                    }
                    assertNotNull(lastPublished, "the simulation must publish during two seconds")

                    val later = readSnapshot(reader, minTick = 120L)
                    val laterCar = assertNotNull(later.entities.find { it.id == RaceScene.CAR_ID })
                    assertTrue(
                        laterCar.position.z > firstCar.position.z + 1.0,
                        "car moved: ${firstCar.position.z} -> ${laterCar.position.z}",
                    )
                    assertTrue(
                        simulation.currentRaceSnapshot().speed > 1f,
                        "speed=${simulation.currentRaceSnapshot().speed}",
                    )
                }
            }
        }
    }

    @Test
    fun `unsupported commands are acknowledged as rejected`() {
        assumeJolt()
        RaceDemoSimulation().use { simulation ->
            RaceDemoServer(port = 0, simulation = simulation).use { server ->
                server.start()
                Socket("127.0.0.1", server.localPort).use { socket ->
                    socket.soTimeout = 5_000
                    val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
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
            RaceDemoSimulation().use { simulation ->
                RaceDemoServer(port = blocker.localPort, simulation = simulation).use { server ->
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

    private fun assumeJolt() {
        val availability = JoltRuntime.availability()
        Assumptions.assumeTrue(
            availability.available,
            "Jolt Physics is unavailable: ${availability.reason}",
        )
    }
}
