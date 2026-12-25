package org.oncraft.ironyard.demo

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Tire friction-circle coupling between throttle pedal and cornering lateral grip. */
class IronYardFrictionCirclePhysicsTest {
    private class Turn(val yawDeg: Double, val endSpeed: Double, val maxSlip: Double, val chordRadius: Double)

    private fun turn(mode: String): Turn {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.PLAYING)
        sim.ready = 0.0
        val c = sim.cars[sim.sel]
        for (q in sim.cars) q.active = q === c
        c.x = 0.0; c.z = 0.0; c.yaw = 0.0; c.vx = 0.0; c.vz = 600.0; c.hp = 100.0
        sim.keyDown("KeyA", false)
        if (mode != "coast") sim.keyDown("KeyW", false)
        val x0 = c.x; val z0 = c.z; val y0 = c.yaw
        var maxSlip = 0.0
        for (i in 1..150) {
            if (mode == "lift" && i == 45) sim.keyUp("KeyW")
            sim.drive(c, 1.0 / 120.0)
            if (i >= 45) {
                val fx = sin(c.yaw); val fz = kotlin.math.cos(c.yaw)
                val fwd = c.vx * fx + c.vz * fz; val lat = c.vx * fz - c.vz * fx
                maxSlip = maxOf(maxSlip, abs(Math.toDegrees(kotlin.math.atan2(lat, abs(fwd) + 1.0))))
            }
        }
        sim.keyUp("KeyA"); sim.keyUp("KeyW")
        val theta = abs(c.yaw - y0)
        val disp = hypot(c.x - x0, c.z - z0)
        val chordR = if (theta > .05) disp / (2.0 * sin(minOf(3.0, theta) / 2.0)) else 0.0
        return Turn(Math.toDegrees(c.yaw - y0), hypot(c.vx, c.vz), maxSlip, chordR)
    }

    @Test
    fun `lifting throttle mid-turn increases nose rotation and tightens arc versus full throttle`() {
        val wot = turn("wot")
        val lift = turn("lift")
        assertTrue(lift.yawDeg > wot.yawDeg + 5.0, "lift-off adds nose tuck-in rotation (${lift.yawDeg} vs ${wot.yawDeg})")
        assertTrue(lift.chordRadius < wot.chordRadius - 50.0, "lift-off tightens geometric arc (${lift.chordRadius} vs ${wot.chordRadius})")
        assertTrue(lift.maxSlip > wot.maxSlip, "lift-off rotates car into slightly larger slip angle (${lift.maxSlip} vs ${wot.maxSlip})")
    }

    @Test
    fun `coasting turn has tighter geometric arc than full-throttle push`() {
        val wot = turn("wot")
        val coast = turn("coast")
        assertTrue(coast.chordRadius < wot.chordRadius * .75, "coasting arc tighter than WOT arc (${coast.chordRadius} vs ${wot.chordRadius})")
    }

    @Test
    fun `MENU cornering ignores throttle friction circle`() {
        fun yawWith(keys: List<String>): Double {
            val sim = IronYardSimulation(7L)
            sim.reset(false, false); sim.setState(IronYardSimulation.State.MENU)
            val c = sim.cars[sim.sel]
            c.x = 0.0; c.z = 0.0; c.yaw = 0.0; c.vx = 0.0; c.vz = 600.0
            sim.keys.add("KeyA"); keys.forEach { sim.keys.add(it) }
            repeat(90) { sim.drive(c, 1.0 / 120.0) }
            return c.yaw
        }
        assertEquals(yawWith(emptyList()), yawWith(listOf("KeyW")), 1e-9, "MENU turnRate unchanged by W throttle")
    }
}
