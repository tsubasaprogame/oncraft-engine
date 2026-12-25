package org.oncraft.ironyard.demo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderJson

/** Bit-for-bit determinism of full multi-heat series through host commands and JSON snapshots. */
class IronYardSeriesDeterminismTest {
    private fun runFullSeries(maxTicks: Int): Triple<String, Int, Double> {
        val host = IronYardDemoSimulation(publishEveryTicks = 10L)
        val sim = host.simulation
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        var cmdId = 0
        fun send(keys: List<String>? = null, action: String? = null) {
            cmdId++
            val ack = host.handleCommand(
                RenderCommand(
                    commandId = "det-$cmdId",
                    kind = RenderCommandKind.SET_IRON_YARD_INPUT,
                    ironYardKeys = keys,
                    ironYardAction = action,
                ),
            )
            assertTrue(ack.accepted, "command rejected: ${ack.code} action=$action")
        }

        var maxHeatSeen = 1
        var snapCount = 0
        var overCount = 0
        var lastOverActionTick = -100
        var lastHeat = sim.heat
        var prevState = sim.state
        val player = sim.cars[sim.sel]

        for (tick in 1..maxTicks) {
            when (tick) {
                5 -> send(action = "tune:1:8")
                10 -> send(action = "tune:2:7")
                15 -> send(action = "tune:10:6")
                20 -> send(action = "paint:#d92f2f")
                25 -> send(action = "tune:15:7")
                30 -> send(action = "go")
            }

            if (tick % 6 == 0) {
                if (sim.state == IronYardSimulation.State.OVER && tick - lastOverActionTick >= 30) {
                    send(action = "again")
                    lastOverActionTick = tick
                    overCount++
                } else if (sim.state == IronYardSimulation.State.PLAYING && sim.ready <= 0.0) {
                    // Deterministic chase controller driven purely by simulation state.
                    val tgt = sim.cars.filter { it !== player && it.hp > 0 }.minByOrNull {
                        kotlin.math.hypot(it.x - player.x, it.z - player.z)
                    }
                    val keys = LinkedHashSet<String>()
                    keys.add("KeyW")
                    if (tgt != null) {
                        val desired = kotlin.math.atan2(tgt.x - player.x, tgt.z - player.z)
                        var d = desired - player.yaw
                        while (d > Math.PI) d -= 2 * Math.PI
                        while (d < -Math.PI) d += 2 * Math.PI
                        if (d > 0.12) keys.add("KeyA") else if (d < -0.12) keys.add("KeyD")
                        if (kotlin.math.abs(d) < 0.3 && player.nos > 35.0) keys.add("ShiftLeft")
                    }
                    if (tick % 480 in 1..40) keys.add("Space")
                    send(keys = keys.sorted())
                }
            }

            val snap = host.stepTick()
            if (sim.heat != lastHeat) {
                maxHeatSeen = maxOf(maxHeatSeen, sim.heat)
                lastHeat = sim.heat
            }
            if (sim.state == IronYardSimulation.State.OVER && prevState != IronYardSimulation.State.OVER) {
                // tracked by overCount above too
            }
            prevState = sim.state
            if (snap != null) {
                // Stream full wire JSON bytes into constant-memory SHA-256 digest (bit-identical check, no OOM).
                digest.update(snap.sequence.toString().toByteArray())
                digest.update(':'.code.toByte())
                digest.update(RenderJson.encode(snap).toByteArray(Charsets.UTF_8))
                snapCount++
            }
        }
        val hex = digest.digest().joinToString("") { "%02x".format(it) } + "#count=$snapCount"
        val totalScore = sim.totals.sum() + sim.cars.sumOf { it.score }
        host.close()
        return Triple(hex, maxHeatSeen, totalScore)
    }

    @Test
    fun `two independent full series runs produce identical per-snapshot JSON and scores`() {
        val a = runFullSeries(9_600)
        val b = runFullSeries(9_600)
        assertEquals(a.first, b.first, "SHA-256 stream over all snapshot JSON payloads must be bit-identical")
        assertEquals(a.second, b.second, "max heat index matches")
        assertEquals(a.third, b.third, "total series scores match exactly")
        assertTrue(a.second >= 2, "series progressed past heat 1 into later heats (maxHeat=${a.second})")
    }
}
