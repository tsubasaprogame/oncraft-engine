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
        val connected = java.util.concurrent.CountDownLatch(1)
        IronYardDemoServer(port = 0, simulation = simulation, onClientConnected = { connected.countDown() }).use { server ->
            server.start()
            Socket("127.0.0.1", server.localPort).use { socket ->
                assertTrue(connected.await(5, java.util.concurrent.TimeUnit.SECONDS), "server did not accept client")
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
    fun `wire input starts heat holds W to accelerate and releases keys cleanly`() {
        val simulation = IronYardDemoSimulation(publishEveryTicks = 1L)
        val sim = simulation.simulation
        val connected = java.util.concurrent.CountDownLatch(1)
        IronYardDemoServer(port = 0, simulation = simulation, onClientConnected = { connected.countDown() }).use { server ->
            server.start()
            Socket("127.0.0.1", server.localPort).use { socket ->
                assertTrue(connected.await(5, java.util.concurrent.TimeUnit.SECONDS), "server did not accept client")
                socket.soTimeout = 5_000
                val reader = BufferedReader(
                    InputStreamReader(socket.getInputStream(), Charsets.UTF_8),
                )
                val output = socket.getOutputStream()
                readSnapshot(reader, minTick = 0L)

                fun send(cmd: RenderCommand): CommandAck {
                    output.write("${RenderJson.encode(cmd)}\n".toByteArray(Charsets.UTF_8))
                    output.flush()
                    return readAck(reader, cmd.commandId)
                }

                fun stepTicks(count: Int): RenderSnapshot {
                    repeat(count) { simulation.stepTick()?.let(server::publish) }
                    return readSnapshot(reader, minTick = simulation.tick)
                }

                // 1. Start race over the wire (`go` UI action).
                val goAck = send(
                    RenderCommand(
                        commandId = "wire-go",
                        kind = RenderCommandKind.SET_IRON_YARD_INPUT,
                        ironYardAction = "go",
                    ),
                )
                assertTrue(goAck.accepted)
                stepTicks(5)
                assertEquals("playing", sim.state.name.lowercase())

                // 2. Hold W over the wire: `ironYardKeys` is a full held set.
                val holdAck = send(
                    RenderCommand(
                        commandId = "wire-hold-w",
                        kind = RenderCommandKind.SET_IRON_YARD_INPUT,
                        ironYardKeys = listOf("KeyW"),
                    ),
                )
                assertTrue(holdAck.accepted)
                stepTicks(1)
                assertTrue("KeyW" in sim.keys, "simulation keyDown applied on next tick from wire keys")

                var maxSpeed = 0
                repeat(18) {
                    val snap = stepTicks(20)
                    val km = snap.ironYardHud!!.speedKmh
                    if (km > maxSpeed) maxSpeed = km
                }
                assertTrue(maxSpeed > 30, "held W must accelerate the car past 30 km/h, max=$maxSpeed")

                // 3. Invalid key name rejected on wire without corrupting held set.
                val badAck = send(
                    RenderCommand(
                        commandId = "wire-bad-key",
                        kind = RenderCommandKind.SET_IRON_YARD_INPUT,
                        ironYardKeys = listOf("Key W!"),
                    ),
                )
                assertFalse(badAck.accepted)
                assertEquals("INVALID_INPUT", badAck.code)

                // 4. Explicit empty list releases all held keys on the server.
                val releaseAck = send(
                    RenderCommand(
                        commandId = "wire-release",
                        kind = RenderCommandKind.SET_IRON_YARD_INPUT,
                        ironYardKeys = emptyList(),
                    ),
                )
                assertTrue(releaseAck.accepted)
                stepTicks(3)
                assertTrue(sim.keys.isEmpty(), "empty ironYardKeys must clear KeyW, got ${sim.keys}")
            }
        }
    }

    @Test
    fun `wire tune paint velocity and angle actions reach authoritative simulation`() {
        val simulation = IronYardDemoSimulation(publishEveryTicks = 1L)
        val sim = simulation.simulation
        val connected = java.util.concurrent.CountDownLatch(1)
        IronYardDemoServer(port = 0, simulation = simulation, onClientConnected = { connected.countDown() }).use { server ->
            server.start()
            Socket("127.0.0.1", server.localPort).use { socket ->
                assertTrue(connected.await(5, java.util.concurrent.TimeUnit.SECONDS), "server did not accept client")
                socket.soTimeout = 5_000
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                val output = socket.getOutputStream()
                readSnapshot(reader, minTick = 0L)

                fun sendAction(id: String, raw: String, value: Double? = null): CommandAck {
                    val cmd = RenderCommand(
                        commandId = id,
                        kind = RenderCommandKind.SET_IRON_YARD_INPUT,
                        ironYardAction = raw,
                        ironYardValue = value,
                    )
                    output.write("${RenderJson.encode(cmd)}\n".toByteArray(Charsets.UTF_8))
                    output.flush()
                    return readAck(reader, id)
                }

                fun advanceAndRead(ticks: Int): RenderSnapshot {
                    repeat(ticks) { simulation.stepTick()?.let(server::publish) }
                    return readSnapshot(reader, minTick = simulation.tick)
                }

                // 1. Category switch + tune via wire action.
                assertTrue(sendAction("w-cat", "category:1").accepted)
                advanceAndRead(2)
                assertEquals(1, sim.catID)

                assertTrue(sendAction("w-tune", "tune:1:4").accepted)
                val tuned = advanceAndRead(1)
                assertEquals(4, sim.cars[sim.sel].cfg[1])
                assertTrue(
                    tuned.ironYardScene!!.meshes.any { it.id in 1000..999999 && it.positions.isNotEmpty() },
                    "new tune sends built geometry on the very next snapshot over wire",
                )
                val cached = advanceAndRead(1)
                assertTrue(
                    cached.ironYardScene!!.meshes.filter { it.id in 1000..999999 }.all { it.positions.isEmpty() },
                    "unchanged built geometry is omitted on following snapshots (server coalesces to newest)",
                )

                // 2. Custom paint over wire changes car root override color.
                assertTrue(sendAction("w-cat0", "category:0").accepted)
                advanceAndRead(1)
                assertTrue(sendAction("w-paint", "paint:#2adfdf").accepted)
                val painted = advanceAndRead(2)
                val carRoot = sim.cars[sim.sel].sceneCar.rootObjectIndex
                val rootObj = painted.ironYardScene!!.objects.single { it.index == carRoot }
                assertEquals("#2adfdf", rootObj.color)
                assertEquals("#2adfdf", sim.cars[sim.sel].paintColor("hood"))

                // 3. Crash-test launch, velocity setting and angle test over wire.
                assertTrue(sendAction("w-test", "test").accepted)
                advanceAndRead(3)
                assertEquals(IronYardSimulation.Mode.TEST, sim.mode)

                assertTrue(sendAction("w-vel", "velocity:65").accepted)
                val velSnap = advanceAndRead(2)
                assertEquals(65, sim.velocityKmh)
                assertEquals(65, velSnap.ironYardHud!!.velocityKmh)

                assertTrue(sendAction("w-ang", "angleTest:3").accepted)
                advanceAndRead(2)
                assertEquals(3, sim.angleTestIndex)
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
