package org.oncraft.ironyard.demo

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Bicycle-model wheelbase effect: short cars pivot tight, long trucks arc wide. */
class IronYardWheelbasePhysicsTest {
    private fun measureRadius(type: Int, state: IronYardSimulation.State, pinMass: Boolean = false): Pair<Double, Double> {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(state)
        sim.ready = 0.0
        sim.sel = type
        val c = sim.cars[type]
        for (q in sim.cars) q.active = q === c
        if (pinMass) { c.m = 1.0; c.fullMass = 1.0 }
        c.x = 0.0; c.z = 0.0; c.yaw = 0.0; c.vx = 0.0; c.vz = 600.0; c.hp = 100.0
        sim.keyDown("KeyW", false); sim.keyDown("KeyA", false)
        var sumRate = 0.0
        var cnt = 0
        var prevYaw = c.yaw
        repeat(360) { k ->
            sim.drive(c, 1.0 / 120.0)
            val dy = c.yaw - prevYaw
            prevYaw = c.yaw
            if (k >= 120) { sumRate += dy * 120.0; cnt++ }
        }
        sim.keyUp("KeyW"); sim.keyUp("KeyA")
        val rate = abs(sumRate / cnt)
        return (hypot(c.vx, c.vz) / rate) to rate
    }

    @Test
    fun `short wheelbase hatch turns tighter than coupe, muscle, hearse and heavy truck`() {
        val rHatch = measureRadius(4, IronYardSimulation.State.PLAYING).first // hot hatch wb 114
        val rCoupe = measureRadius(1, IronYardSimulation.State.PLAYING).first // sport coupe wb 128
        val rMuscle = measureRadius(0, IronYardSimulation.State.PLAYING).first // muscle wb 142
        val rHearse = measureRadius(3, IronYardSimulation.State.PLAYING).first // hearse wb 160
        val rBaja = measureRadius(6, IronYardSimulation.State.PLAYING).first // Baja wb 158
        assertTrue(rHatch < rCoupe && rCoupe < rHearse,
            "radius ordering hatch < coupe < hearse: $rHatch < $rCoupe < $rHearse")
        assertTrue(rHatch < rMuscle && rHatch < rBaja * .7,
            "hot hatch radius ($rHatch) much tighter than muscle ($rMuscle) and Baja ($rBaja)")
        assertTrue(rHearse > rMuscle, "long wheelbase hearse arcs wider than muscle ($rHearse vs $rMuscle)")
    }

    @Test
    fun `wheelbase groups have ordered mean turn radii across all nine models`() {
        val radii = (0 until 9).map { measureRadius(it, IronYardSimulation.State.PLAYING).first }
        val shortGroup = listOf(radii[1], radii[4], radii[8]).average() // wb 128, 114, 114
        val midGroup = listOf(radii[0], radii[5], radii[7]).average() // wb 142, 148, 142
        val longGroup = listOf(radii[2], radii[3], radii[6]).average() // wb 158, 160, 158
        assertTrue(shortGroup < midGroup * .85 && midGroup < longGroup * .95,
            "ordered model groups by wheelbase: short=$shortGroup mid=$midGroup long=$longGroup")
    }

    @Test
    fun `MENU steering rate stays independent of wheelbase calibration`() {
        val (rShort, rateShort) = measureRadius(4, IronYardSimulation.State.MENU, pinMass = true)
        val (rLong, rateLong) = measureRadius(3, IronYardSimulation.State.MENU, pinMass = true)
        assertEquals(rateLong, rateShort, .05, "MENU lab yaw rate unchanged by wheelbase factor")
        assertEquals(rLong, rShort, 5.0, "MENU radius same for equal mass and speed")
    }
}
