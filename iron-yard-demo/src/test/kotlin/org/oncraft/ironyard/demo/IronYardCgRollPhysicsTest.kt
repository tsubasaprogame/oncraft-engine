package org.oncraft.ironyard.demo

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Center-of-gravity / track width roll physics in cornering and side impacts. */
class IronYardCgRollPhysicsTest {
    private fun cornerRollStats(type: Int, frontOil: Boolean = false): Triple<Double, Double, Double> {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.PLAYING)
        sim.ready = 0.0
        sim.sel = type
        val c = sim.cars[type]
        for (q in sim.cars) q.active = q === c
        c.x = 0.0; c.z = 0.0; c.yaw = 0.0; c.vx = 0.0; c.vz = 700.0; c.hp = 100.0
        if (frontOil) sim.props.slicks += IronYardProps.Slick(60, 0.0, c.l * .28, sim.time - 10.0, 52.0)
        sim.keyDown("KeyW", false); sim.keyDown("KeyA", false)
        var sum = 0.0; var cnt = 0; var maxAbs = 0.0
        repeat(240) { k ->
            sim.drive(c, 1.0 / 120.0)
            if (frontOil) { c.x = 0.0; c.z = 0.0 }
            maxAbs = maxOf(maxAbs, abs(c.roll))
            assertTrue(abs(c.roll) <= 13.0 + 1e-9, "roll never exceeds +-13 deg clamp")
            if (k >= 120) { sum += abs(c.roll); cnt++ }
        }
        sim.keyUp("KeyW"); sim.keyUp("KeyA")
        return Triple(sum / cnt, maxAbs, Math.toDegrees(c.yaw))
    }

    @Test
    fun `higher CG tall trucks lean more in corners than low wide coupe within clamp`() {
        val (coupeMean, _, _) = cornerRollStats(1) // sport coupe low H=63
        val (bajaMean, _, _) = cornerRollStats(6) // Baja tall H=90, r=23
        val (pickupMean, _, _) = cornerRollStats(2) // pickup tall H=90, r=23
        assertTrue(bajaMean > coupeMean + .25, "Baja truck leans more than low coupe (${bajaMean} vs ${coupeMean} deg)")
        assertTrue(pickupMean > coupeMean + .25, "pickup leans more than low coupe (${pickupMean} vs ${coupeMean} deg)")
    }

    @Test
    fun `straight driving without steering produces no lateral-G body roll`() {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.PLAYING)
        sim.ready = 0.0
        sim.sel = 6
        val c = sim.cars[6] // tall Baja truck, player car without steering input
        for (q in sim.cars) q.active = q === c
        c.x = 0.0; c.z = 0.0; c.yaw = 0.0; c.vx = 0.0; c.vz = 700.0; c.hp = 100.0
        sim.keyDown("KeyW", false)
        var maxRollAfterSettle = 0.0
        repeat(180) { k ->
            sim.drive(c, 1.0 / 120.0)
            if (k >= 60) maxRollAfterSettle = maxOf(maxRollAfterSettle, abs(c.roll))
        }
        assertTrue(maxRollAfterSettle < 0.05, "straight acceleration without steer has near-zero lateral roll ($maxRollAfterSettle)")
    }

    @Test
    fun `side impact roll impulse scales with CG height ratio on same mass and model`() {
        assertEquals(1.0, IronYardCar.cgTrackFactor(IronYardSimulation(7L).let { it.reset(false, false); it.cars[7] }), 1e-6)

        // Same car, same mass and same direct hit load; only ground clearance / CG height r changes.
        fun kickForClearance(rWheel: Double): Pair<Double, Double> {
            val sim = IronYardSimulation(7L)
            sim.reset(false, false)
            sim.setState(IronYardSimulation.State.PLAYING)
            val c = sim.cars[0]
            c.x = 0.0; c.z = 0.0; c.yaw = 0.0; c.vx = 0.0; c.vz = 0.0; c.hp = 100.0
            c.r = rWheel
            val factor = IronYardCar.cgTrackFactor(c)
            sim.hit(c, -1.0, 0.0, c.x + c.w, 0.0, 500.0, 0.0, 500.0)
            return abs(c.rollV) to factor
        }
        val (kickLow, fLow) = kickForClearance(15.0)
        val (kickHigh, fHigh) = kickForClearance(26.0)
        assertTrue(fHigh > fLow + .1, "larger clearance/height gives higher CG ratio ($fHigh vs $fLow)")
        assertEquals(fHigh / fLow, kickHigh / kickLow, .02, "roll kick scales linearly with CG factor on identical hit load ($kickHigh vs $kickLow)")
    }
}
