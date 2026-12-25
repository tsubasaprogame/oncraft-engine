package org.oncraft.ironyard.demo

import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Start grid geometry and pre-start countdown freeze / launch contracts. */
class IronYardStartGridAndCountdownTest {
    @Test
    fun `full grid with max bumpers has zero overlaps and faces arena center`() {
        for (seed in listOf(1L, 7L, 42L)) {
            val sim = IronYardSimulation(seed)
            sim.reset(false, false)
            for (c in sim.cars) { sim.fit(c, 1, 9); sim.fit(c, 2, 9) }
            sim.handleAction("go", null)
            assertEquals(3.0, sim.ready, 1e-9, "race starts with 3s countdown")

            for (i in sim.cars.indices) {
                val c = sim.cars[i]
                assertTrue(c.active)
                c.hull = sim.outline(c)
                // Position vector dot forward vector: negative -> pointing inward to center.
                val dotInward = c.x * sin(c.yaw) + c.z * cos(c.yaw)
                assertTrue(dotInward < 0.0, "car $i faces inward toward arena center (dot=$dotInward)")
                for (j in i + 1 until sim.cars.size) {
                    val q = sim.cars[j]
                    q.hull = sim.outline(q)
                    assertEquals(null, sim.overlap(c, q), "no hull overlap between car $i and $q on grid")
                }
            }
        }
    }

    @Test
    fun `cars and round timer stay frozen throughout countdown and pre-held throttle launches on green`() {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.handleAction("go", null)
        val snapshotPos = sim.cars.map { doubleArrayOf(it.x, it.z, it.yaw, it.vx, it.vz) }
        sim.keys.add("KeyW"); sim.keys.add("ShiftLeft")

        repeat(60) { sim.advance(1.0 / 60.0) } // 1s of countdown -> ready 2.0
        assertEquals(2.0, sim.ready, 1e-6)
        assertEquals(0.0, sim.time, 0.0, "round clock stays 0 during countdown")
        for ((i, c) in sim.cars.withIndex()) {
            assertEquals(snapshotPos[i][0], c.x, 0.0, "car $i x unchanged during countdown")
            assertEquals(snapshotPos[i][1], c.z, 0.0, "car $i z unchanged during countdown")
            assertEquals(snapshotPos[i][2], c.yaw, 0.0, "car $i yaw unchanged during countdown")
        }

        // Run out remaining countdown (~2.2s), plus 0.3s of green race time.
        repeat(150) { sim.advance(1.0 / 60.0) }
        assertEquals(0.0, sim.ready, 1e-9)
        val p = sim.cars[sim.sel]
        assertTrue(p.vz < -100.0 || hypot(p.vx, p.vz) > 100.0, "pre-held W+Shift launches car briskly once countdown ends (speed=${hypot(p.vx, p.vz)})")
        assertTrue(sim.time > 0.0, "round clock starts advancing after green light")
        assertTrue(p.boost, "pre-held Shift engages nitro boost on start launch")
    }

    @Test
    fun `pause during countdown freezes ready and KeyR resets start cleanly`() {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.handleAction("go", null)
        repeat(30) { sim.advance(1.0 / 60.0) } // 0.5s into countdown
        assertEquals(2.5, sim.ready, 1e-6)

        sim.keyDown("KeyP", false)
        assertEquals(IronYardSimulation.State.PAUSED, sim.state)
        repeat(60) { sim.advance(1.0 / 60.0) }
        assertEquals(2.5, sim.ready, 1e-9, "paused countdown timer does not tick down")
        sim.keyDown("KeyP", false) // unpause via key P -> action again on PAUSED
        assertEquals(IronYardSimulation.State.PLAYING, sim.state)

        // Restart via KeyR mid-countdown: resets ready, time and damage cleanly.
        sim.handleAction("go", null)
        repeat(24) { sim.advance(1.0 / 60.0) }
        val p = sim.cars[sim.sel]
        p.hp = 64.0
        sim.keyDown("KeyR", false)
        assertEquals(3.0, sim.ready, 1e-9, "KeyR restarts 3s countdown cleanly")
        assertEquals(0.0, sim.time, 1e-9)
        assertEquals(100.0, p.hp, 1e-9, "KeyR restores car HP on grid reset")
    }
}
