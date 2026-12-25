package org.oncraft.ironyard.demo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Side-flank physical narrowing from accumulated door damage and ejected doors. */
class IronYardSideHullPhysicsTest {
    private fun cross(o: DoubleArray, a: DoubleArray, b: DoubleArray): Double =
        (a[0] - o[0]) * (b[1] - o[1]) - (a[1] - o[1]) * (b[0] - o[0])

    @Test
    fun `outline stays convex with battered sides, missing doors and extreme end crush`() {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.PLAYING)
        val c = sim.cars[0]
        var checked = 0
        for (dL in listOf(0.0, .4, 1.0, 3.0, 8.0, 20.0))
            for (fL in listOf(false, true))
                for (dR in listOf(0.0, .5, 4.0, 15.0))
                    for (fR in listOf(false, true)) {
                        c.damage["L"] = dL; c.damage["R"] = dR
                        c.parts["doorL"]?.free = fL; c.parts["doorR"]?.free = fR
                        c.crush["FL"] = 21.0; c.crush["F"] = 17.0; c.crush["BL"] = 14.0
                        c.yaw = .57; c.x = 10.0; c.z = -20.0
                        val h = sim.outline(c)
                        var pos = 0; var neg = 0
                        for (i in h.indices) {
                            val cr = cross(h[i], h[(i + 1) % 8], h[(i + 2) % 8])
                            if (cr > 1e-6) pos++ else if (cr < -1e-6) neg++
                        }
                        assertTrue(pos == 0 || neg == 0, "outline convex for SAT under side damage (dL=$dL fL=$fL)")
                        checked++
                    }
        assertEquals(96, checked)
    }

    private fun sideContactDistance(batterR: Double, doorFree: Boolean): Double {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.PLAYING)
        val v = sim.cars[0]; val b = sim.cars[1]
        v.x = 0.0; v.z = 0.0; v.yaw = 0.0
        v.damage["R"] = batterR
        if (doorFree) v.parts["doorR"]?.free = true
        v.hull = sim.outline(v)
        var z = -120.0
        while (z < 120.0) {
            b.x = z; b.z = 0.0; b.yaw = 0.0
            b.hull = sim.outline(b)
            if (sim.overlap(v, b) != null) return z
            z += .25
        }
        error("side cars never overlapped")
    }

    @Test
    fun `battered and doorless right flank contacts at closer lateral distance while left stays intact`() {
        val intact = sideContactDistance(0.0, false)
        val battered = sideContactDistance(8.0, true)
        assertTrue(battered > intact + 3.5, "car coming from -x side touches battered right flank at closer center distance ($intact vs $battered)")

        val sim = IronYardSimulation(7L)
        sim.reset(false, false); sim.setState(IronYardSimulation.State.PLAYING)
        val c = sim.cars[0]
        c.x = 0.0; c.z = 0.0; c.yaw = 0.0
        c.damage["R"] = 10.0; c.parts["doorR"]?.free = true
        val h = sim.outline(c)
        val maxLeftX = h.maxOf { it[0] }
        val minRightX = h.minOf { it[0] }
        assertTrue(maxLeftX > 45.0, "left flank width unchanged when only right side battered (maxX=$maxLeftX)")
        assertTrue(minRightX > -(maxLeftX - 3.0), "right flank narrowed relative to left ($minRightX vs $maxLeftX)")
    }

    @Test
    fun `light rubs below threshold and heavy damage cap behave sensibly`() {
        val intact = sideContactDistance(.4, false)
        assertEquals(sideContactDistance(0.0, false), intact, 1e-6, "tiny rubs below threshold do not narrow hull")
        val extreme = sideContactDistance(200.0, true)
        assertTrue(extreme > sideContactDistance(8.0, true) - 6.0, "inset saturates at modest cap instead of shrinking hull away ($extreme)")
    }

    @Test
    fun `MENU outline keeps fixed lab calibration independent of side damage`() {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.MENU)
        val c = sim.cars[0]
        c.x = 0.0; c.z = 0.0; c.yaw = .3
        val clean = sim.outline(c).map { it.copyOf() }
        c.damage["R"] = 50.0; c.parts["doorR"]?.free = true
        val hurt = sim.outline(c)
        for (i in clean.indices) {
            assertEquals(clean[i][0], hurt[i][0], 1e-12)
            assertEquals(clean[i][1], hurt[i][1], 1e-12)
        }
    }
}
