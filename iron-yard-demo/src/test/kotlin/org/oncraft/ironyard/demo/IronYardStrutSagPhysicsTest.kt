package org.oncraft.ironyard.demo

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Static body posture sag from damaged individual suspension struts (susp per corner). */
class IronYardStrutSagPhysicsTest {

    private fun solo(state: IronYardSimulation.State = IronYardSimulation.State.PLAYING): Pair<IronYardSimulation, IronYardCar> {
        val sim = IronYardSimulation(23L)
        sim.reset(false, false)
        sim.setState(state)
        sim.ready = 0.0
        sim.dry = true
        val p = sim.cars[sim.sel]
        for (q in sim.cars) q.active = q === p
        p.x = 0.0; p.z = 0.0; p.yaw = 0.0; p.vx = 0.0; p.vz = 0.0; p.hp = 100.0
        return sim to p
    }

    private fun settle(sim: IronYardSimulation, p: IronYardCar, seconds: Double = 2.5) {
        repeat((seconds * 120).toInt()) {
            sim.drive(p, 1.0 / 120.0)
            assertTrue(abs(p.roll) <= 13.0 + 1e-9 && abs(p.pitch) <= 9.0 + 1e-9, "angles stay within clamps")
        }
    }

    @Test
    fun `collapsed front struts settle nose down and healthy car stays level`() {
        val (s0, healthy) = solo()
        settle(s0, healthy)
        assertTrue(abs(healthy.pitch) < .08 && abs(healthy.roll) < .08, "fresh parked car settles nearly level (${healthy.pitch}, ${healthy.roll})")

        val (s1, noseDown) = solo()
        noseDown.susp["FL"] = 2.2; noseDown.susp["FR"] = 2.2
        settle(s1, noseDown)
        assertTrue(noseDown.pitch > healthy.pitch + 2.5, "front strut collapse settles nose-down (${noseDown.pitch} vs ${healthy.pitch})")

        val (s2, tailDown) = solo()
        tailDown.susp["BL"] = 2.2; tailDown.susp["BR"] = 2.2
        settle(s2, tailDown)
        assertTrue(tailDown.pitch < healthy.pitch - 2.5, "rear strut collapse settles tail-down/nose-up (${tailDown.pitch} vs ${healthy.pitch})")
    }

    @Test
    fun `left and right strut collapse lean body symmetrically to damaged side`() {
        val (sL, left) = solo()
        left.susp["FL"] = 1.8; left.susp["BL"] = 1.8
        settle(sL, left)

        val (sR, right) = solo()
        right.susp["FR"] = 1.8; right.susp["BR"] = 1.8
        settle(sR, right)

        assertTrue(left.roll < -2.5, "damaged left struts lean body left (roll=${left.roll})")
        assertTrue(right.roll > 2.5, "damaged right struts lean body right (roll=${right.roll})")
        assertEquals(-left.roll, right.roll, .05, "mirror-symmetric strut damage gives mirror-symmetric lean")

        val (sOne, single) = solo()
        single.susp["FL"] = 2.0
        settle(sOne, single)
        assertTrue(single.roll < -1.0, "single collapsed FL strut pulls left-front corner down (roll=${single.roll})")
    }

    @Test
    fun `MENU lab posture is not altered by strut damage and equilibrium is steady`() {
        val (sM, mp) = solo(IronYardSimulation.State.MENU)
        mp.susp["FL"] = 2.4; mp.susp["BL"] = 2.0; mp.susp["FR"] = 2.4
        settle(sM, mp, 1.5)
        assertTrue(abs(mp.roll) < .05 && abs(mp.pitch) < .05, "MENU keeps reference level posture on damaged struts (${mp.roll}, ${mp.pitch})")

        val (sP, p) = solo()
        p.susp["FL"] = 2.0; p.susp["BL"] = 1.4
        settle(sP, p, 2.0)
        val r1 = p.roll; val p1 = p.pitch
        settle(sP, p, 1.0)
        assertEquals(r1, p.roll, .02, "strut sag converges to static spring equilibrium roll")
        assertEquals(p1, p.pitch, .02, "strut sag converges to static spring equilibrium pitch")
    }

    @Test
    fun `rendered car root pose and ride height reflect strut sag and strut sink in PLAYING`() {
        val (sim, p) = solo()
        p.susp["FL"] = 2.0; p.susp["FR"] = 2.0; p.susp["BL"] = .2; p.susp["BR"] = .2
        settle(sim, p, 2.0)
        val presentation = IronYardPresentation(1280, 720)
        val snap = presentation.snapshot(sim, 1.0 / 60.0, 1, 1)
        val rootObj = snap.ironYardScene!!.objects.first { it.index == p.sceneCar.rootObjectIndex }
        assertEquals(p.pitch / IronYardMath.DEG, rootObj.rotation.x, 1e-4, "root pitch follows sagged body pitch")
        assertEquals(p.roll / IronYardMath.DEG, rootObj.rotation.z, 1e-4, "root roll follows sagged body roll")

        val pPitch = p.pitch
        assertEquals(p.hop - p.sink, rootObj.position.y, 1e-4, "root Y sits lower by strut sink")
        assertEquals((p.susp["FL"]!! + p.susp["FR"]!! + p.susp["BL"]!! + p.susp["BR"]!!) * .18, p.sink, 1e-6,
            "strut sink equals bounded sum of corner strut damage")
        assertTrue(p.sink > .6, "damaged struts lower overall body ride height via sink (${p.sink})")

        // Restore struts: sink returns to tire-only value and posture recovers level.
        for (k in listOf("FL", "FR", "BL", "BR")) p.susp[k] = 0.0
        settle(sim, p, 2.5)
        assertTrue(abs(p.pitch - pPitch) > 1.0 && abs(p.pitch) < .1, "repaired struts restore level body posture (${p.pitch})")
        presentation.snapshot(sim, 1.0 / 60.0, 1, 3)
        assertTrue(p.sink < .01, "sink drops back to zero once struts and tires are healthy (${p.sink})")
    }
}
