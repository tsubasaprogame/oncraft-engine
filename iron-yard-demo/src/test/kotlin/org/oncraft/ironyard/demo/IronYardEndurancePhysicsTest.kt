package org.oncraft.ironyard.demo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.oncraft.render.api.RenderCommand
import org.oncraft.render.api.RenderCommandKind
import org.oncraft.render.api.RenderJson

/** Long-duration resource soak after physics slices: queue bounds, finiteness and no slowdown blowup. */
class IronYardEndurancePhysicsTest {
    @Test
    fun `6 minutes of continuous multi-heat derby action keep queues bounded and physics finite`() {
        val host = IronYardDemoSimulation(publishEveryTicks = 5L)
        val sim = host.simulation
        val totalTicks = 21_600 // 360 s at 60 Hz = 6 minutes simulated
        val segLen = 2_160 // 36 s sim per segment -> 10 segments
        val segMs = DoubleArray(totalTicks / segLen)
        var maxLoose = 0
        var maxLiveProps = 0
        var maxSound = 0
        var maxBlasts = 0
        var maxTracker = 0
        var maxWrecksInRound = 0
        var nonFiniteCount = 0
        var roundTransitions = 0
        var lastHeatSeen = sim.heat

        fun send(tick: Int, keys: List<String>? = null, action: String? = null) {
            val ack = host.handleCommand(
                RenderCommand(
                    commandId = "end-$tick-$action-${keys?.joinToString("") ?: "k"}",
                    kind = RenderCommandKind.SET_IRON_YARD_INPUT,
                    ironYardKeys = keys,
                    ironYardAction = action,
                ),
            )
            assertTrue(ack.accepted, "command rejected: ${ack.code}")
        }

        for (tick in 1..totalTicks) {
            if (tick % 60 == 0) {
                when (sim.state) {
                    IronYardSimulation.State.OVER -> {
                        // Alternate straight next heat vs garage retune between rounds.
                        if (roundTransitions % 2 == 0) send(tick, action = "again")
                        else send(tick, action = "back")
                    }
                    IronYardSimulation.State.PAUSED -> send(tick, action = "again")
                    IronYardSimulation.State.MENU -> {
                        if (sim.mode == IronYardSimulation.Mode.SHOP) {
                            val cat = (tick / 60) % 12 + 1
                            val opt = (tick / 60) % 10
                            send(tick, action = "tune:$cat:$opt")
                            send(tick + 1, action = "go")
                        }
                    }
                    else -> Unit
                }
            }

            if (sim.state == IronYardSimulation.State.PLAYING && tick % 6 == 0) {
                val keys = sortedSetOf("KeyW")
                when ((tick / 180) % 3) {
                    0 -> keys.add("KeyA")
                    1 -> keys.add("KeyD")
                }
                if ((tick / 90) % 4 == 0) keys.add("ShiftLeft")
                if ((tick / 300) % 7 == 0) keys.add("Space")
                send(tick, keys = keys.toList())
            }

            val t0 = System.nanoTime()
            val snap = host.stepTick()
            val dtNs = System.nanoTime() - t0
            segMs[(tick - 1) / segLen] += dtNs / 1_000_000.0

            if (sim.heat != lastHeatSeen) {
                lastHeatSeen = sim.heat
                roundTransitions++
            }

            maxLoose = maxOf(maxLoose, sim.props.loose.size)
            maxLiveProps = maxOf(maxLiveProps, sim.props.live.size)
            maxSound = maxOf(maxSound, sim.soundEvents.size)
            maxBlasts = maxOf(maxBlasts, sim.props.blasts.size)
            maxTracker = maxOf(maxTracker, host.presentation.meshTracker.allocatedCount)

            var wrecks = 0
            for (c in sim.cars) {
                if (c.hp <= 0) wrecks++
                if (tick % 200 == 0) {
                    if (!c.x.isFinite() || !c.z.isFinite() || !c.vx.isFinite() || !c.vz.isFinite() ||
                        !c.hp.isFinite() || !c.heat.isFinite() || !c.tankIntegrity.isFinite() ||
                        !c.tankFuel.isFinite() || !c.roll.isFinite() || !c.pitch.isFinite() || !c.yaw.isFinite()
                    ) nonFiniteCount++
                }
            }
            maxWrecksInRound = maxOf(maxWrecksInRound, wrecks)

            if (tick % 1_800 == 0 && snap != null) {
                // Sampled JSON serialization proves full wire contract still encodable after long run.
                val json = RenderJson.encode(snap)
                assertTrue(json.length < 8 * 1024 * 1024, "snapshot stays under 8 MiB client cap even after long soak")
            }
        }
        host.close()

        val first3 = segMs.take(3).sum()
        val last3 = segMs.takeLast(3).sum()
        println("ENDURANCE 360s: segMsPer36s=${segMs.map { it.toInt() }}, first3=$first3, last3=$last3, maxLoose=$maxLoose, maxLiveProps=$maxLiveProps, maxSound=$maxSound, maxTracker=$maxTracker, maxWrecksInRound=$maxWrecksInRound, heats=$lastHeatSeen")

        assertEquals(0, nonFiniteCount, "no non-finite physics values during 6 minutes of action")
        assertTrue(maxLoose <= 50, "loose debris bounded by lifetime/cap cleanup (max=$maxLoose)")
        assertTrue(maxSound <= 512, "sound event queue bounded under continuous impacts (max=$maxSound)")
        assertTrue(maxTracker < 2_500, "dynamic mesh tracker does not leak ids over 6 min (max=$maxTracker)")
        assertTrue(maxWrecksInRound >= 2, "long soak produced real knockouts and damage (maxWrecksInRound=$maxWrecksInRound)")
        assertTrue(roundTransitions >= 2 || lastHeatSeen >= 2, "series progressed through multiple rounds")
        // Detect genuine quadratic performance blowup while tolerating normal CPU jitter on shared host.
        assertTrue(last3 < first3 * 2.5 + 2_000.0, "sim cost per segment does not blow up over 6 min (first3=$first3 ms vs last3=$last3 ms)")
    }
}
