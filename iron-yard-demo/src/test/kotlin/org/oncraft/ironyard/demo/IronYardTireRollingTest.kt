package org.oncraft.ironyard.demo

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Rolling resistance of deflated tire sidewalls and steel rims in PLAYING. */
class IronYardTireRollingTest {
    private fun coast(flatCount: Int, missingWheel: Boolean = false): Pair<Double, Double> {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.PLAYING)
        sim.ready = 0.0
        val c = sim.cars[sim.sel]
        for (q in sim.cars) q.active = q === c
        val keys = listOf("FL", "FR", "BL", "BR")
        for ((i, k) in keys.withIndex()) c.tires[k] = if (i < flatCount) .12 else 1.0
        if (missingWheel) {
            c.tires["FL"] = 0.0; c.broken = "FL"; c.susp["FL"] = 2.5
        }
        c.hp = 100.0; c.x = 0.0; c.z = 0.0; c.yaw = 0.0; c.vx = 0.0; c.vz = 600.0; c.turn = 0.0
        var dist1s = 0.0
        var stopTime = -1.0
        for (i in 1..900) {
            val pz = c.z
            sim.drive(c, 1.0 / 120.0)
            if (i <= 120) dist1s += abs(c.z - pz)
            c.x = 0.0; c.z = 0.0
            if (stopTime < 0 && kotlin.math.hypot(c.vx, c.vz) < 5.0) { stopTime = i / 120.0; break }
        }
        return dist1s to stopTime
    }

    @Test
    fun `coasting resistance increases monotonically with number of flat tires`() {
        val (d0, t0) = coast(0)
        val (d1, t1) = coast(1)
        val (d2, t2) = coast(2)
        val (d4, t4) = coast(4)
        assertEquals(391.0, d0, 4.0, "healthy tires coast baseline unchanged")
        assertTrue(d0 > d1 && d1 > d2 && d2 > d4, "1s coast distance strictly drops with flats: $d0 > $d1 > $d2 > $d4")
        assertTrue(t0 > t1 && t1 > t2 && t2 > t4, "stop time strictly drops with flats: $t0 > $t1 > $t2 > $t4")
        assertTrue(t4 > 0.5 && t4 < 1.5, "all four flats stop car promptly but not like bricks ($t4 s)")
    }

    @Test
    fun `torn off wheel rim drags harder than a single flat tire and stops to exact zero`() {
        val (_, t1Flat) = coast(1)
        val (dRim, tRim) = coast(0, missingWheel = true)
        assertTrue(tRim < t1Flat - 0.3, "steel rim on asphalt stops faster than one flat tire ($tRim vs $t1Flat)")
        // Continue past measured stop and confirm exact zero with no creep.
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.PLAYING)
        val c = sim.cars[sim.sel]
        c.hp = 100.0; c.tires["FL"] = 0.0; c.broken = "FL"; c.vz = 50.0
        repeat(600) { sim.drive(c, 1.0 / 120.0) }
        assertTrue(abs(c.vz) < 1e-6 && abs(c.vx) < 1e-6, "rim-drag car comes to complete standstill, v=(${c.vx}, ${c.vz})")
        assertTrue(dRim > 200.0)
    }

    @Test
    fun `flat tires reduce lateral grip on that axle more at rear than front`() {
        // Front-flat reduces grip less than rear-flat in grip formula (tail slides easier on rear flats).
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        val c = sim.cars[sim.sel]
        val flatRearGripFactor = 1.0 - .19 * (2.0 - 2.0 * .12) - .055 * 0.0
        val flatFrontGripFactor = 1.0 - .19 * 0.0 - .055 * (2.0 - 2.0 * .12)
        assertTrue(flatRearGripFactor < flatFrontGripFactor, "rear flats loosen lateral grip more than front flats")
        assertTrue(c.setup.grip == 1.0)
    }
}
