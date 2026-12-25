package org.oncraft.ironyard.demo

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Brake disc thermal accumulation and fade from repeated hard stops (PLAYING only). */
class IronYardBrakeFadePhysicsTest {

    private fun solo(): Pair<IronYardSimulation, IronYardCar> {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.PLAYING)
        sim.ready = 0.0
        sim.dry = true
        val c = sim.cars[sim.sel]
        for (q in sim.cars) q.active = q === c
        c.x = 0.0; c.z = 0.0; c.yaw = 0.0; c.vx = 0.0; c.vz = 900.0; c.turn = 0.0; c.hp = 100.0
        return sim to c
    }

    private class Stop(val time: Double, val dist: Double, val heatAfter: Double)

    private fun measureStop(sim: IronYardSimulation, c: IronYardCar, extraKey: String? = null): Stop {
        sim.keyDown("KeyS", false)
        if (extraKey != null) sim.keyDown(extraKey, false)
        val z0 = c.z
        var t = 0.0
        for (i in 1..1200) {
            sim.drive(c, 1.0 / 120.0)
            t = i / 120.0
            if (hypot(c.vx, c.vz) < 5.0) break
        }
        sim.keyUp("KeyS")
        if (extraKey != null) sim.keyUp(extraKey)
        return Stop(t, abs(c.z - z0), c.brakeHeat)
    }

    @Test
    fun `first single stop stays below fade onset and matches zero heat baseline bit for bit`() {
        val (sim, c) = solo()
        val s1 = measureStop(sim, c)
        assertTrue(s1.heatAfter > .08, "first stop heats brake discs ($s1)")
        assertTrue(s1.heatAfter < .35, "first stop stays below fade onset 0.35: heat=${s1.heatAfter}")

        // Reference zero-heat baseline: clear brakeHeat before every drive tick.
        val (sim2, c2) = solo()
        sim2.keyDown("KeyS", false)
        for (i in 1..1200) {
            c2.brakeHeat = 0.0
            sim2.drive(c2, 1.0 / 120.0)
            if (hypot(c2.vx, c2.vz) < 5.0) break
        }
        assertEquals(abs(c2.z - 0.0), s1.dist, 1e-6, "below fade onset first stop distance is exact zero-heat baseline")
    }

    @Test
    fun `repeated back to back full stops heat discs above onset and lengthen braking distance`() {
        val (sim, c) = solo()
        val stops = ArrayList<Stop>()
        repeat(7) {
            c.vx = 0.0; c.vz = 900.0; c.yaw = 0.0; c.turn = 0.0; c.x = 0.0; c.z = 0.0; c.hp = 100.0
            stops.add(measureStop(sim, c))
        }
        val peakHeat = stops.maxOf { it.heatAfter }
        assertTrue(peakHeat > .55, "back-to-back stops push brake heat well past 0.55 (peak=$peakHeat)")
        val last = stops.last()
        val first = stops.first()
        assertTrue(last.dist > first.dist * 1.15,
            "overheated 7th stop is at least 15% longer than 1st (${last.dist} vs ${first.dist})")
        assertTrue(last.time > first.time * 1.10,
            "overheated stop also takes measurably longer (${last.time} vs ${first.time})")
    }

    @Test
    fun `S plus Space equality holds even under hot brake fade and rest cooling restores brakes`() {
        val (simA, a) = solo()
        a.brakeHeat = .9
        val sAlone = measureStop(simA, a)
        val (simB, b) = solo()
        b.brakeHeat = .9
        val sBoth = measureStop(simB, b, "Space")
        assertEquals(sAlone.time, sBoth.time, 1e-9, "S+Space time identical to S under fade")
        assertEquals(sAlone.dist, sBoth.dist, .05, "S+Space distance matches S under fade (sub-tick stop cutoff tolerance)")

        // Cool at standstill: massive rotor cools with ~7s thermal time constant (longer than pads).
        a.vx = 0.0; a.vz = 0.0
        repeat(22 * 120) { simA.drive(a, 1.0 / 120.0) }
        assertTrue(a.brakeHeat < .08, "22s parked cooling brings rotor heat near zero (${a.brakeHeat})")
        a.vz = 900.0
        val sRecovered = measureStop(simA, a)
        val (simF, fresh) = solo()
        val sFresh = measureStop(simF, fresh)
        assertEquals(sFresh.dist, sRecovered.dist, sFresh.dist * .01, "cooled brakes regain fresh stopping distance within 1%")
    }

    @Test
    fun `MENU neither integrates nor applies brake heat fade`() {
        val (sim1, m1) = solo()
        sim1.setState(IronYardSimulation.State.MENU)
        m1.brakeHeat = .9; m1.vz = 800.0
        repeat(60) { sim1.drive(m1, 1.0 / 120.0) }
        assertEquals(.9, m1.brakeHeat, 0.0, "MENU never integrates brakeHeat")

        // Handbrake is read from keys in MENU; compare brake travel with heat .9 vs heat 0.
        val (simA, a) = solo()
        simA.setState(IronYardSimulation.State.MENU)
        a.brakeHeat = 0.0; a.vz = 800.0; a.hop = 0.0
        simA.keyDown("Space", false)
        val zA = a.z
        repeat(40) { simA.drive(a, 1.0 / 120.0) }
        val dA = abs(a.z - zA)

        val (simB, b) = solo()
        simB.setState(IronYardSimulation.State.MENU)
        b.brakeHeat = 1.2; b.vz = 800.0; b.hop = 0.0
        simB.keyDown("Space", false)
        val zB = b.z
        repeat(40) { simB.drive(b, 1.0 / 120.0) }
        val dB = abs(b.z - zB)
        assertEquals(dA, dB, 1e-9, "MENU handbrake distance identical regardless of brakeHeat")
    }

    @Test
    fun `HUD flags overheated brakes in PLAYING only`() {
        val (sim, p) = solo()
        val pres = IronYardPresentation(1280, 720)
        p.brakeHeat = .75
        val hotHud = pres.snapshot(sim, 1.0 / 60.0, 1, 1).ironYardHud!!
        assertTrue(hotHud.damage.contains("ТОРМОЗА ПЕРЕГРЕТЫ"), "hot brakes flagged in HUD: ${hotHud.damage}")

        p.brakeHeat = .2
        val coolHud = pres.snapshot(sim, 1.0 / 60.0, 1, 2).ironYardHud!!
        assertTrue(!coolHud.damage.contains("ТОРМОЗА ПЕРЕГРЕТЫ"), "cool brakes have no tag")

        p.brakeHeat = .9
        sim.setState(IronYardSimulation.State.MENU)
        val menuHud = pres.snapshot(sim, 1.0 / 60.0, 1, 3).ironYardHud!!
        assertTrue(!menuHud.damage.contains("ТОРМОЗА ПЕРЕГРЕТЫ"), "MENU never shows PLAYING brake tag")
    }

    @Test
    fun `throttle fighting handbrake heats discs much faster than ordinary service S cycles`() {
        fun runCycles(handbrakeDrag: Boolean): Pair<Double, Int> {
            val (sim, c) = solo()
            var peak = 0.0
            var hotTicks = 0
            repeat(6) {
                // Speed build-up run before each braking event.
                sim.keyUp("Space"); sim.keyUp("KeyS"); sim.keyDown("KeyW", false)
                repeat(120) { sim.drive(c, 1.0 / 120.0); c.x = 0.0; c.z = 0.0 }
                if (handbrakeDrag) {
                    sim.keyDown("Space", false) // keep KeyW down: engine fights handbrake
                    repeat(84) { sim.drive(c, 1.0 / 120.0); c.x = 0.0; c.z = 0.0 }
                    sim.keyUp("Space")
                } else {
                    sim.keyUp("KeyW"); sim.keyDown("KeyS", false)
                    repeat(84) { sim.drive(c, 1.0 / 120.0); c.x = 0.0; c.z = 0.0 }
                    sim.keyUp("KeyS")
                }
                peak = maxOf(peak, c.brakeHeat)
                repeat(36) { sim.drive(c, 1.0 / 120.0); c.x = 0.0; c.z = 0.0 }
            }
            // Count ticks above fade onset over another 2s pass after peak heat state.
            repeat(240) { sim.drive(c, 1.0 / 120.0); if (c.brakeHeat > .35) hotTicks++ }
            return peak to hotTicks
        }
        val (peakDrag, hotDrag) = runCycles(true)
        val (peakS, _) = runCycles(false)
        assertTrue(peakDrag > .55, "repeated W+Space drag pushes rotor heat past 0.55 ($peakDrag)")
        assertTrue(peakDrag > peakS + .25, "handbrake+throttle heats much faster than service S ($peakDrag vs $peakS)")
    }
}
