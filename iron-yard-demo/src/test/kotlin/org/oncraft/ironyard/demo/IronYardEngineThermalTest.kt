package org.oncraft.ironyard.demo

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Newton-law engine cooling, nose-crush radiator degradation and overheat power derating. */
class IronYardEngineThermalTest {
    private fun wotCar(crushF: Double, engine: Double, state: IronYardSimulation.State = IronYardSimulation.State.PLAYING): Pair<IronYardSimulation, IronYardCar> {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(state)
        sim.ready = 0.0
        val p = sim.cars[sim.sel]
        for (q in sim.cars) q.active = q === p
        p.crush["F"] = crushF
        p.engine = engine
        p.x = 0.0; p.z = 0.0; p.yaw = 0.0; p.vx = 0.0; p.vz = 0.0; p.hp = 100.0
        sim.keyDown("KeyW", false)
        return sim to p
    }

    private fun runWot(sim: IronYardSimulation, p: IronYardCar, ticks: Int) {
        repeat(ticks) {
            sim.drive(p, 1.0 / 120.0)
            // Isolate longitudinal thermal/drive physics from arena walls or props.
            p.x = 0.0; p.z = 0.0
        }
    }

    @Test
    fun `stock car on full throttle never overheats or loses drive power`() {
        val (sim, p) = wotCar(0.0, 0.0)
        runWot(sim, p, 120 * 12)
        assertTrue(p.heat < 0.80, "fresh car thermal equilibrium stays below overheat threshold: heat=${p.heat}")
        assertTrue(p.vz > 820.0, "stock car reaches normal top speed under sustained WOT: vz=${p.vz}")
    }

    @Test
    fun `crushed radiator and worn engine overheat progressively and derate drive`() {
        val (simMid, mid) = wotCar(8.0, 0.4)
        runWot(simMid, mid, 120 * 10)
        val (simHot, hot) = wotCar(14.0, 0.8)
        runWot(simHot, hot, 120 * 10)
        assertTrue(mid.heat < 0.80, "moderate nose crush runs warm but stays below overheat derate: mid.heat=${mid.heat}")
        assertTrue(hot.heat > 0.92 && hot.heat > mid.heat + 0.2,
            "heavy nose crush approaches/crosses overheat threshold well above moderate crush: ${hot.heat} vs ${mid.heat}")
        assertTrue(hot.vz in 250.0..700.0, "crushed-radiator car loses top-end pull under sustained WOT (stock ~875): vz=${hot.vz}")
    }

    @Test
    fun `easing off throttle cools overheated engine below threshold and restores power`() {
        val (sim, p) = wotCar(16.0, 1.0)
        runWot(sim, p, 120 * 9) // 9s WOT on severely crushed radiator
        assertTrue(p.heat > 1.08, "car is genuinely overheated after sustained WOT on crushed radiator: ${p.heat}")
        sim.keyUp("KeyW")
        var coolTicks = 0
        for (i in 1..1200) {
            sim.drive(p, 1.0 / 120.0)
            p.x = 0.0; p.z = 0.0
            coolTicks = i
            if (p.heat < 0.85) break
        }
        assertTrue(coolTicks in 30..900, "coasting cools engine below 0.85 within 0.25..7.5s: ${coolTicks / 120.0}s")
        // Thermal recovery toward equilibrium continues and is stable/bounded.
        runWot(sim, p, 1) // no KeyW held -> coasts further, heat decreases or stays low
        assertTrue(p.heat < 0.85)
    }

    @Test
    fun `overheat derate does not weaken service brakes`() {
        fun brakeTicks(initialHeat: Double): Int {
            val (sim, p) = wotCar(0.0, 0.0)
            p.heat = initialHeat
            p.vz = 875.0
            sim.keyUp("KeyW")
            sim.keyDown("KeyS", false)
            var n = 0
            repeat(900) {
                // Keep heat pinned for comparison of pure brake force
                val hBefore = p.heat
                sim.drive(p, 1.0 / 120.0)
                p.heat = maxOf(hBefore, initialHeat - 0.02)
                n++
                if (p.vz <= 0.0) return n
            }
            return n
        }
        val coolTicks = brakeTicks(0.35)
        val hotTicks = brakeTicks(1.45)
        assertEquals(coolTicks, hotTicks, "service brake stopping time independent of engine heat")
    }

    @Test
    fun `MENU never updates heat and ignores thermal derate`() {
        val (sim, p) = wotCar(14.0, 0.8, state = IronYardSimulation.State.MENU)
        p.heat = 1.4
        val (simRef, ref) = wotCar(14.0, 0.8, state = IronYardSimulation.State.MENU)
        ref.heat = 0.35
        runWot(sim, p, 300)
        runWot(simRef, ref, 300)
        assertEquals(1.4, p.heat, 1e-12, "MENU does not integrate heat")
        assertEquals(ref.vz, p.vz, 1e-9, "MENU accel identical regardless of heat value")
    }
}
