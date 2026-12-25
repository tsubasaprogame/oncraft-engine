package org.oncraft.ironyard.demo

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Hard landing scrub and post-touchdown damper recovery window (PLAYING only). */
class IronYardLandingScrubPhysicsTest {

    private class DropResult(val sim: IronYardSimulation, val car: IronYardCar, val preSpeed: Double, val postSpeed: Double)

    private fun dropToGround(h0: Double, vx0: Double = 0.0, vz0: Double = 520.0, state: IronYardSimulation.State = IronYardSimulation.State.PLAYING): DropResult {
        val sim = IronYardSimulation(53L)
        sim.reset(false, false)
        sim.setState(state)
        sim.ready = 0.0
        sim.dry = true
        val c = sim.cars[sim.sel]
        for (q in sim.cars) q.active = q === c
        c.x = 0.0; c.z = 0.0; c.yaw = 0.0; c.vx = vx0; c.vz = vz0; c.turn = 0.0; c.hp = 100.0
        c.hop = h0; c.up = 0.0
        var prevH = hypot(c.vx, c.vz)
        repeat(600) {
            val wasAir = c.hop > 0.0
            sim.drive(c, 1.0 / 120.0)
            if (wasAir && c.hop == 0.0) {
                return DropResult(sim, c, prevH, hypot(c.vx, c.vz))
            }
            prevH = hypot(c.vx, c.vz)
        }
        throw AssertionError("car never landed from hop=$h0")
    }

    private fun lat(c: IronYardCar) = abs(c.vx * kotlin.math.cos(c.yaw) - c.vz * kotlin.math.sin(c.yaw))

    @Test
    fun `hard landing scrubs horizontal speed and gentle touchdown barely changes speed`() {
        val hard = dropToGround(48.0)
        assertTrue(hard.car.landRecover > .3 && hard.car.landShock > .2, "drop from 48 triggers hard landing window: shock=${hard.car.landShock} rec=${hard.car.landRecover}")
        val lossHard = 1.0 - hard.postSpeed / hard.preSpeed

        val soft = dropToGround(4.0)
        assertTrue(soft.car.landRecover <= 0.0, "drop from 4 below 140 impact threshold sets no recovery window")
        val lossSoft = 1.0 - soft.postSpeed / soft.preSpeed

        assertTrue(lossHard in .03..0.09, "hard landing loses ~4-6% horizontal speed in touch (got $lossHard)")
        assertTrue(lossSoft < .012, "gentle touchdown has only negligible rolling loss ($lossSoft)")
        assertTrue(lossHard > lossSoft + .025, "hard landing scrubs clearly more than gentle touch ($lossHard vs $lossSoft)")
    }

    @Test
    fun `saturated shocks soften lateral bite right after landing and recover within window`() {
        val dA = dropToGround(55.0, vx0 = 220.0)
        val dB = dropToGround(55.0, vx0 = 220.0)
        val a = dA.car; val b = dB.car
        assertEquals(b.landShock, a.landShock, 1e-9, "identical drop yields identical landShock")
        b.landRecover = 0.0 // suppress damper-saturation dip on B (full grip immediately)
        repeat(18) { // 0.15s post-landing lateral scrub comparison
            dA.sim.drive(a, 1.0 / 120.0)
            dB.sim.drive(b, 1.0 / 120.0)
            b.landRecover = 0.0
        }
        assertTrue(lat(a) > lat(b) + 5.0, "saturated shocks hold less lateral grip right after landing (${lat(a)} vs ${lat(b)})")

        // After full recovery window passes, lateral decay equals unsaturated baseline exactly.
        repeat(60) { dA.sim.drive(a, 1.0 / 120.0); dB.sim.drive(b, 1.0 / 120.0); b.landRecover = 0.0 }
        assertEquals(0.0, a.landRecover, 0.0, "landRecover reached exact zero after 0.4s window")
        a.vx = 150.0; b.vx = 150.0; a.vz = b.vz
        repeat(12) { dA.sim.drive(a, 1.0 / 120.0); dB.sim.drive(b, 1.0 / 120.0) }
        assertEquals(lat(b), lat(a), 1e-6, "after recovery window lateral grip is back to full baseline")
    }

    @Test
    fun `higher drop impact gives stronger shock and larger horizontal speed scrub monotonically`() {
        val d1 = dropToGround(30.0)
        val d2 = dropToGround(100.0)
        assertTrue(d1.car.landShock > 0.0 && d2.car.landShock > d1.car.landShock, "higher drop yields higher landShock (${d1.car.landShock} < ${d2.car.landShock})")
        val loss1 = 1.0 - d1.postSpeed / d1.preSpeed
        val loss2 = 1.0 - d2.postSpeed / d2.preSpeed
        assertTrue(loss2 > loss1 + .01, "higher drop scrubs more horizontal speed ($loss1 vs $loss2)")
        assertTrue(loss1 in .01..0.06 && loss2 in .03..0.10, "scrub losses stay in bounded physical band ($loss1, $loss2)")
    }

    @Test
    fun `MENU landing never triggers scrub or damper recovery timer`() {
        val d = dropToGround(70.0, vx0 = 100.0, state = IronYardSimulation.State.MENU)
        assertEquals(-1.0, d.car.landRecover, 0.0, "MENU never starts PLAYING landRecover timer")
        assertEquals(0.0, d.car.landShock, 0.0, "MENU never writes landShock")
    }
}
