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
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class IronYardPropsTcpFxTest {
    @Test
    fun `wire-held W rams fuel and oil drums producing FX pool objects and explosion sound over TCP`() {
        val simulation = IronYardDemoSimulation(publishEveryTicks = 1L)
        val sim = simulation.simulation
        IronYardDemoServer(port = 0, simulation = simulation).use { server ->
            server.start()
            Socket("127.0.0.1", server.localPort).use { socket ->
                socket.soTimeout = 5_000
                val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                val output = socket.getOutputStream()

                fun send(cmd: RenderCommand): CommandAck {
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

                var lastTick = readSnapshot(reader, 0L).tick
                fun stepTicks(count: Int): RenderSnapshot {
                    repeat(count) { simulation.stepTick()?.let(server::publish) }
                    return readSnapshot(reader, lastTick + 1L).also { lastTick = it.tick }
                }

                fun action(id: String, verb: String): CommandAck = send(
                    RenderCommand(
                        schemaVersion = RENDER_SCHEMA_VERSION,
                        commandId = id,
                        kind = RenderCommandKind.SET_IRON_YARD_INPUT,
                        ironYardAction = verb,
                    ),
                )

                assertTrue(action("go", "go").accepted)
                assertTrue(
                    send(
                        RenderCommand(
                            schemaVersion = RENDER_SCHEMA_VERSION,
                            commandId = "keys-w",
                            kind = RenderCommandKind.SET_IRON_YARD_INPUT,
                            ironYardKeys = listOf("KeyW"),
                        ),
                    ).accepted,
                )
                sim.ready = 0.0
                stepTicks(2)
                assertEquals("playing", sim.state.name.lowercase())

                val player = sim.cars[sim.sel]
                val rootIdx = player.sceneCar.rootObjectIndex
                assertTrue(rootIdx >= 0)

                // Move rival cars far from test drum so only our player breaks it deterministically.
                sim.cars.filter { it !== player }.forEachIndexed { idx, other ->
                    other.x = -900.0 + idx * 180.0
                    other.z = -900.0
                    other.vx = 0.0
                    other.vz = 0.0
                }

                val fireIdx = sim.scene.fxPools["Fire"].orEmpty().map { it.index }.toSet()
                val smokeIdx = sim.scene.fxPools["Smoke"].orEmpty().map { it.index }.toSet()
                val scorchIdx = sim.scene.fxPools["Scorch"].orEmpty().map { it.index }.toSet()
                val oilIdx = sim.scene.fxPools["Oil"].orEmpty().map { it.index }.toSet()

                var fireSeen = false
                var smokeSeen = false
                var scorchSeen = false
                var oilSeen = false
                var fireAndSmokeTogether = false
                var explosionSoundSeen = false

                val boomFirst = sim.props.props.firstOrNull { it.t.kind == "boom" }
                val oilFirst = sim.props.props.firstOrNull { it.t.kind == "oil" }
                val targets = listOfNotNull(boomFirst, oilFirst) +
                    sim.props.props.filter { it !== boomFirst && it !== oilFirst && (it.t.kind == "boom" || it.t.kind == "oil") }
                assertTrue(targets.isNotEmpty())

                // Drive into up to 4 drums from clean placement 180 units away toward center.
                val diag = StringBuilder()
                for ((attempt, prop) in targets.take(4).withIndex()) {
                    val b = prop.body ?: continue
                    val tx = b.C[0]
                    val tz = b.C[2]
                    val len = hypot(tx, tz).let { if (it < 1.0) 1.0 else it }
                    // Direction from drum toward arena center (open ground).
                    val ux = -tx / len
                    val uz = -tz / len
                    val px = tx + ux * 180.0
                    val pz = tz + uz * 180.0
                    val yaw = atan2(tx - px, tz - pz)
                    player.x = px; player.z = pz; player.yaw = yaw
                    player.X = px; player.Z = pz; player.A = yaw
                    player.vx = sin(yaw) * 120.0; player.vz = cos(yaw) * 120.0
                    player.hp = 100.0
                    player.nos = 80.0
                    sim.ready = 0.0

                    var minDist = Double.POSITIVE_INFINITY
                    for (round in 0 until 22) { // 22 * 2 ticks = 44 ticks (~0.73s) per approach
                        minDist = minOf(minDist, hypot(player.x - tx, player.z - tz))
                        val snap = stepTicks(2)
                        val objects = snap.ironYardScene?.objects.orEmpty()
                        val fVisible = objects.any { it.index in fireIdx && it.visible && it.blend && it.alpha > 0.0 && it.alpha <= 1.0 }
                        val sVisible = objects.any { it.index in smokeIdx && it.visible && it.blend && it.alpha > 0.0 && it.alpha <= 1.0 }
                        fireSeen = fireSeen || fVisible
                        smokeSeen = smokeSeen || sVisible
                        fireAndSmokeTogether = fireAndSmokeTogether || (fVisible && sVisible)
                        scorchSeen = scorchSeen || objects.any { it.index in scorchIdx && it.visible && it.alpha in 0.0..1.0 }
                        oilSeen = oilSeen || objects.any {
                            it.index in oilIdx && it.visible && it.blend && it.alpha in 0.0..1.0 && it.scale.x > 5.0
                        }
                        explosionSoundSeen = explosionSoundSeen || (snap.ironYardHud?.sound.orEmpty().any { it.kind == "explosion" })
                    }
                    diag.append("attempt $attempt kind=${prop.t.kind} start=(${px.toInt()},${pz.toInt()}) drum=(${tx.toInt()},${tz.toInt()}) minDist=${minDist.toInt()} endPos=(${player.x.toInt()},${player.z.toInt()}) v=(${player.vx.toInt()},${player.vz.toInt()}) propHp=${prop.hp.toInt()} broken=${prop.broken} state=${sim.state} ready=${sim.ready} | ")
                    if (fireSeen && smokeSeen && scorchSeen && oilSeen && fireAndSmokeTogether && explosionSoundSeen) break
                }

                assertTrue(fireSeen, "FX Fire override arrived over TCP JSON; diag=$diag")
                assertTrue(smokeSeen, "FX Smoke override arrived over TCP JSON")
                assertTrue(fireAndSmokeTogether, "fire and smoke coexist in the same snapshot")
                assertTrue(scorchSeen, "FX Scorch override arrived over TCP JSON")
                assertTrue(oilSeen, "FX Oil slick override arrived over TCP JSON")
                assertTrue(explosionSoundSeen, "explosion sound event arrived in ironYardHud.sound over TCP")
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
