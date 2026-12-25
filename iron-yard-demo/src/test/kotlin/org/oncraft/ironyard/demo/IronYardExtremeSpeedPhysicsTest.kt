package org.oncraft.ironyard.demo

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Nitro over-speed slam damage scaling above 1150 u/s without changing normal fight band. */
class IronYardExtremeSpeedPhysicsTest {
    private fun singleLoss(closing: Double, ignoreZoneCd: Boolean = false): Double {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.PLAYING)
        val c = sim.cars[0]
        c.x = 0.0; c.z = 0.0; c.yaw = 0.0; c.hp = 100.0
        sim.time = 10.0
        // Fixed loadC speed=600, slide=0 (non-graze) -> only closing differs via overShock.
        sim.hit(c, 0.0, 1.0, 0.0, c.l * .85, 600.0, 0.0, closing, ignoreZoneCd)
        return 100.0 - c.hp
    }

    @Test
    fun `closing up to 1150 threshold leaves force unchanged and above scales smoothly`() {
        assertEquals(singleLoss(700.0), singleLoss(1150.0), 1e-9, "below 1150 u/s closing has zero overShock bonus")
        val l1500 = singleLoss(1500.0)
        val l2200 = singleLoss(2200.0)
        val l3000 = singleLoss(3000.0)
        assertTrue(l1500 > singleLoss(1150.0) + .5 && l2200 > l1500 + 1.5 && l3000 > l2200 + 2.0,
            "over-speed loss scales monotonically: ${singleLoss(1150.0)} < $l1500 < $l2200 < $l3000")
    }

    @Test
    fun `explosions ignore car impact overShock factor`() {
        assertEquals(singleLoss(600.0, true), singleLoss(3000.0, true), 1e-9,
            "ignoreZoneCooldown blast damage uses only blast overpressure model")
    }

    @Test
    fun `extreme head-on collisions escalate without pinball rebound explosion`() {
        fun headOn(vClose: Double): Triple<Double, Double, Double> {
            val sim = IronYardSimulation(7L)
            sim.reset(false, false); sim.setState(IronYardSimulation.State.PLAYING); sim.ready = 0.0
            val a = sim.cars[sim.sel]; val b = sim.cars[0]
            for (q in sim.cars) q.active = q === a || q === b
            a.x = 0.0; a.z = -180.0; a.yaw = 0.0; a.vz = vClose * .5; a.hp = 100.0
            b.x = 0.0; b.z = 180.0; b.yaw = Math.PI; b.vz = -vClose * .5; b.hp = 100.0
            var lostA = 0.0; var prevA = 100.0; var minVz = 0.0; var crush = 0.0
            repeat(240) {
                sim.solve(1.0 / 120.0)
                if (a.hp < prevA) lostA += prevA - a.hp
                prevA = a.hp
                if (a.hp <= 0) { a.hp = 100.0; prevA = 100.0 }
                minVz = minOf(minVz, a.vz)
                crush = maxOf(crush, a.crush["F"] ?: 0.0)
            }
            return Triple(lostA, minVz, crush)
        }
        val (l1200, reb1200, crush1200) = headOn(1200.0)
        val (l2000, _, crush2000) = headOn(2000.0)
        val (l2800, reb2800, crush2800) = headOn(2800.0)
        assertTrue(l1200 > 0 && l2000 > l1200 + 2.0 && l2800 > l2000 + 3.0,
            "head-on HP loss grows across nitro range: $l1200 / $l2000 / $l2800")
        assertTrue(crush2800 > crush1200 + 2.0, "heavy nose crush grows on extreme slam ($crush1200 vs $crush2800)")
        assertTrue(abs(reb1200) < 350.0 && abs(reb2800) < 500.0, "rebound stays controlled, no pinball bounce ($reb1200, $reb2800)")
    }

    @Test
    fun `extreme T-bone keeps chassis angles and arena containment safe`() {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false); sim.setState(IronYardSimulation.State.PLAYING); sim.ready = 0.0
        val a = sim.cars[sim.sel]; val b = sim.cars[0]
        for (q in sim.cars) q.active = q === a || q === b
        a.x = 0.0; a.z = -180.0; a.yaw = 0.0; a.vz = 2400.0 * .75; a.hp = 100.0
        b.x = -(a.w + b.l + 2); b.z = 0.0; b.yaw = Math.PI / 2; b.vx = 2400.0 * .66; b.hp = 100.0
        repeat(240) {
            sim.solve(1.0 / 120.0)
            a.hp = 100.0; b.hp = 100.0
            for (c in listOf(a, b)) {
                assertTrue(abs(c.roll) <= 13.0 + 1e-9 && abs(c.pitch) <= 9.0 + 1e-9, "angles inside clamps")
                assertTrue(c.x.isFinite() && c.z.isFinite())
                for (pt in c.hull) assertTrue(hypot(c.x + pt[0], c.z + pt[1]) <= 1148.5, "stays inside arena wall")
            }
        }
    }
}
