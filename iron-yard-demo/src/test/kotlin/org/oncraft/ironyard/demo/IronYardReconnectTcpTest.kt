package org.oncraft.ironyard.demo

import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Socket
import org.junit.jupiter.api.Test
import org.oncraft.render.api.CommandAck
import org.oncraft.render.api.RENDER_SCHEMA_VERSION
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderSnapshot
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class IronYardReconnectTcpTest {
    private val markFloats = 240 * 12

    @Test
    fun `second TCP client receives full marks and dynamic geometry resync after mid-race reconnect`() {
        val simulation = IronYardDemoSimulation(publishEveryTicks = 1L)
        val sim = simulation.simulation
        IronYardDemoServer(port = 0, simulation = simulation).use { server ->
            server.start()

            fun send(output: java.io.OutputStream, reader: BufferedReader, cmd: RenderCommand): CommandAck {
                output.write("${RenderJson.encode(cmd)}\n".toByteArray(Charsets.UTF_8))
                output.flush()
                while (true) {
                    val line = reader.readLine() ?: error("server closed before ack ${cmd.commandId}")
                    when (val m = RenderJson.decodeServerMessage(line)) {
                        is CommandAck -> if (m.commandId == cmd.commandId) return m
                        else -> Unit
                    }
                }
            }

            fun actionCmd(id: String, verb: String) = RenderCommand(
                schemaVersion = RENDER_SCHEMA_VERSION,
                commandId = id,
                kind = RenderCommandKind.SET_IRON_YARD_INPUT,
                ironYardAction = verb,
            )

            val preDisconnectDynIds: MutableSet<Int> = HashSet()
            var initialMarksPresent = false
            var brokenPropBeforeDisconnect = false

            // ---- Client 1 session ----
            Socket("127.0.0.1", server.localPort).use { socket1 ->
                socket1.soTimeout = 5_000
                val reader1 = BufferedReader(InputStreamReader(socket1.getInputStream(), Charsets.UTF_8))
                val out1 = socket1.getOutputStream()
                readSnapshot(reader1, 0L)

                // Build custom tuning parts (dynamic built meshes) in shop.
                assertTrue(send(out1, reader1, actionCmd("c1-preset", "preset:1")).accepted)
                repeat(3) { simulation.stepTick()?.let(server::publish) }
                assertTrue(
                    send(
                        out1, reader1,
                        RenderCommand(
                            schemaVersion = RENDER_SCHEMA_VERSION,
                            commandId = "c1-go",
                            kind = RenderCommandKind.SET_IRON_YARD_INPUT,
                            ironYardAction = "go",
                        ),
                    ).accepted,
                )
                sim.ready = 0.0
                repeat(4) { simulation.stepTick()?.let(server::publish) }

                // Leave real skid marks via trace() and then let dirty flag flush.
                val player = sim.cars[sim.sel]
                sim.time = 0.0
                sim.nextMark = 0.0
                player.skid = true
                player.x = 0.0; player.z = 0.0
                sim.trace()
                sim.time = 0.05
                player.x = 35.0
                sim.trace()
                repeat(3) { simulation.stepTick()?.let(server::publish) }
                initialMarksPresent = sim.marks.any { it != 0f }
                assertTrue(initialMarksPresent, "skid marks written before disconnect")
                player.skid = false

                // Create realistic dirty battle state via the simulation's own breakProp
                // (physics-driven breakage is already proven by IronYardPropsTcpFxTest and
                // the battle soak): broken debris bodies, blasts, scorch, oil and FX pools.
                val boom = sim.props.props.first { it.t.kind == "boom" }
                val oil = sim.props.props.first { it.t.kind == "oil" }
                player.hp = 100.0
                sim.props.breakProp(boom, nx = 0.0, nz = 1.0, vn = 350.0, src = player)
                sim.props.breakProp(oil, nx = 0.0, nz = 1.0, vn = 350.0, src = player)
                repeat(20) {
                    player.hp = 100.0
                    simulation.stepTick()?.let(server::publish)
                }
                brokenPropBeforeDisconnect = sim.props.props.any { it.broken }
                simulation.handleCommand(
                    RenderCommand(
                        schemaVersion = RENDER_SCHEMA_VERSION,
                        commandId = "c1-release",
                        kind = RenderCommandKind.SET_IRON_YARD_INPUT,
                        ironYardKeys = emptyList(),
                    ),
                )
                repeat(12) { simulation.stepTick()?.let(server::publish) }

                // Read recent snapshots from client 1 to record active dynamic mesh ids.
                var s = readSnapshot(reader1, simulation.tick - 5L)
                for (m in s.ironYardScene?.meshes.orEmpty()) if (m.positions.isNotEmpty()) preDisconnectDynIds += m.id
                // Ensure we sample at least one mesh-bearing frame:
                for (i in 0 until 20) {
                    if (preDisconnectDynIds.isNotEmpty()) break
                    simulation.stepTick()?.let(server::publish)
                    s = readSnapshot(reader1, simulation.tick)
                    for (m in s.ironYardScene?.meshes.orEmpty()) if (m.positions.isNotEmpty()) preDisconnectDynIds += m.id
                }
                // Also include currently active dynamic ids (positions may be cache-only on wire right now).
                for (m in s.ironYardScene?.meshes.orEmpty()) preDisconnectDynIds += m.id
                assertTrue(preDisconnectDynIds.isNotEmpty(), "active dynamic meshes exist before disconnect")
                assertTrue(!sim.marksDirty, "marksDirty already flushed before reconnect")
            }
            assertTrue(brokenPropBeforeDisconnect, "a barrel broke before reconnect (dirty prop/FX scene state)")

            // Run 30 ticks with NO client connected so connect-burst from client 1 is long gone.
            repeat(30) { simulation.stepTick()?.let(server::publish) }

            // ---- Client 2 (reconnecting client) ----
            Socket("127.0.0.1", server.localPort).use { socket2 ->
                socket2.soTimeout = 5_000
                val reader2 = BufferedReader(InputStreamReader(socket2.getInputStream(), Charsets.UTF_8))

                var gotFullMarks = false
                var gotFullDynGeometry = false
                var gotSceneConsistent = false
                var checkedSnapshots = 0

                // Read less frequently than 60Hz publishing to provoke server coalescing
                // of full-sync snapshots in `pendingSnapshot`.
                var loops = 0
                var lastReadTick = -1L
                // Up to ~70 loops * 2 ticks = 140 ticks: covers connect one-shot resync
                // AND the periodic 120-tick marks/meshes full refresh if coalescing
                // dropped the connect snapshot.
                while (loops < 70 && !(gotFullMarks && gotFullDynGeometry && gotSceneConsistent)) {
                    loops += 1
                    repeat(2) { simulation.stepTick()?.let(server::publish) }
                    // Read the next delivered snapshot in stream order (never skip past one).
                    val snap = readSnapshot(reader2, lastReadTick + 1L)
                    lastReadTick = snap.tick
                    checkedSnapshots += 1
                    val sc = snap.ironYardScene
                    if (sc != null) {
                        if (sc.marksChanged && sc.marks.size == markFloats && sc.marks.any { it != 0.0 }) {
                            gotFullMarks = true
                        }
                        for (m in sc.meshes) {
                            if (m.id in preDisconnectDynIds && m.positions.isNotEmpty()) {
                                gotFullDynGeometry = true
                            }
                            assertTrue(m.positions.all { it.isFinite() })
                        }
                        val idxs = sc.objects.map { it.index }
                        assertEquals(idxs.size, idxs.toSet().size, "no duplicate overrides on reconnect")
                        if (sc.objects.isNotEmpty()) gotSceneConsistent = true
                    }
                }

                assertTrue(gotFullMarks, "reconnecting client received full non-empty skid marks (checked $checkedSnapshots snapshots)")
                assertTrue(gotFullDynGeometry, "reconnecting client received full geometry for pre-existing dynamic meshes")
                assertTrue(gotSceneConsistent, "scene objects delivered to reconnecting client")
            }
        }
    }

    private fun readSnapshot(reader: BufferedReader, minTick: Long): RenderSnapshot {
        while (true) {
            val line = reader.readLine() ?: error("server closed before snapshot tick >= $minTick")
            when (val m = RenderJson.decodeServerMessage(line)) {
                is RenderSnapshot -> if (m.tick >= minTick) return m
                else -> Unit
            }
        }
    }
}
