package org.oncraft.ironyard.demo

import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IronYardSimulationTest {
    @Test
    fun `crash bench passes all 81 contacts`() {
        val sim = IronYardSimulation()
        val fail = sim.bench()
        assertTrue(fail.isEmpty(), "failures: " + fail.joinToString { "car=${it.car} test=${it.angle} zone=${it.zone} hp=${it.hp}" })
        assertEquals(81, sim.labPass)
    }

    @Test
    fun `series scoring nitro gain and round transitions`() {
        val sim = IronYardSimulation()
        sim.garage()
        sim.newHeat(1)
        sim.ready = 0.0
        sim.keys.add("ShiftLeft")
        repeat(45) { sim.solve(1.0 / 120.0) }
        val tc = sim.cars[sim.sel]
        val fast = tc.boost && tc.nos < 55 && hypot(tc.vx, tc.vz) > tc.basePower * .44

        sim.keys.clear()
        val target = sim.cars[(sim.sel + 1) % 9]
        tc.x = 0.0; tc.z = 0.0; tc.yaw = 0.0; tc.vx = 0.0; tc.vz = 690.0; tc.turn = 0.0
        target.x = 0.0; target.z = tc.l + target.l + 14; target.yaw = Math.PI
        target.vx = 0.0; target.vz = 0.0; target.turn = 0.0
        val reserve = tc.nos
        sim.contact(tc, target, 0.0, 1.0, 0.0, tc.l + 7)
        val gained = tc.score > 0 && tc.nos > reserve

        sim.finish()
        val snap = sim.totals.copyOf()
        sim.newHeat(2)
        val kept = sim.cars.all { it.score == 0 && sim.totals[it.i] == snap[it.i] }
        sim.finish()
        sim.newHeat(3)
        sim.finish()
        val ok = fast && gained && kept && sim.finalized && sim.totals.all { it.isFinite() }
        assertTrue(ok, "fast=$fast gained=$gained kept=$kept finalized=${sim.finalized}")
        sim.totals.fill(0.0)
        sim.heat = 1
        sim.garage()
    }

    @Test
    fun `same seed and inputs produce identical crash results`() {
        fun run(): List<Double> {
            val sim = IronYardSimulation(0x5EED1234L)
            sim.launch(false)
            sim.angleTestIndex = 2
            sim.launch(false)
            sim.keys.add("KeyW")
            sim.keys.add("KeyD")
            repeat(420) { sim.solve(1.0 / 120.0) }
            val out = ArrayList<Double>()
            for (c in sim.cars) {
                out += c.hp
                out += c.x
                out += c.z
                out += c.yaw
                out += c.score.toDouble()
                out += c.loss.toDouble()
                for (p in c.parts.values) {
                    val v = p.mesh?.v ?: continue
                    out += v.sumOf { it.toDouble() }
                }
            }
            return out
        }
        assertEquals(run(), run())
    }

    @Test
    fun `matrix passes every build speed and double-hit scenario`() {
        val sim = IronYardSimulation()
        val passed = sim.matrix()
        val expected = IronYardData.presets.size * sim.cars.size * 4 * 81
        assertEquals(expected, passed)
        assertEquals(IronYardSimulation.Mode.SHOP, sim.mode)
        assertEquals(IronYardSimulation.State.MENU, sim.state)
    }

    @Test
    fun `advance enforces countdown and nitro drains while boosting`() {
        val sim = IronYardSimulation()
        sim.setCategory(0)
        sim.factoryReset()
        sim.newHeat(1)
        val c = sim.cars[sim.sel]
        for (q in sim.cars) if (q !== c) q.active = false
        assertEquals(IronYardSimulation.State.PLAYING, sim.state)
        sim.advance(1.0)
        // dt is clamped to 0.05s per frame like requestAnimationFrame
        assertEquals(2.95, sim.ready, 1e-9)
        assertEquals(0.0, sim.time, 1e-9)
        repeat(40) { sim.advance(0.05) }
        assertEquals(0.95, sim.ready, 1e-9)
        repeat(19) { sim.advance(0.05) }
        assertEquals(0.0, sim.ready, 1e-9)
        assertEquals(0.0, sim.time, 1e-9)
        sim.advance(0.0)
        val sx = c.x
        val sz = c.z
        sim.keys.add("KeyW")
        repeat(120) { sim.advance(1.0 / 120.0) }
        assertTrue(hypot(c.x - sx, c.z - sz) > 1.0, "car should move")
        val before = c.nos
        sim.keys.add("ShiftLeft")
        var engaged = false
        repeat(20) {
            sim.advance(0.05)
            if (c.boost) engaged = true
        }
        assertTrue(engaged, "boost should engage: nos=${c.nos} hp=${c.hp} state=${sim.state} keys=${sim.keys}")
        assertTrue(c.nos < before, "nitro should drain")
    }
}
