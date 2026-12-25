package org.oncraft.ironyard.demo

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sign
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Verified reverse-gear kinematics, brake-to-reverse transition and AI wall recovery. */
class IronYardReverseKinematicsTest {
    private fun solo(): Pair<IronYardSimulation, IronYardCar> {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.PLAYING)
        sim.ready = 0.0
        val p = sim.cars[sim.sel]
        for (q in sim.cars) q.active = q === p
        p.hp = 100.0; p.turn = 0.0
        return sim to p
    }

    @Test
    fun `reverse steering with left wheel swings nose right and rear left like bicycle model`() {
        val (sim, p) = solo()
        p.x = 0.0; p.z = 0.0; p.yaw = 0.0; p.vx = 0.0; p.vz = -250.0
        sim.keyDown("KeyS", false); sim.keyDown("KeyA", false)
        repeat(60) { sim.drive(p, 1.0 / 120.0) }
        assertTrue(p.yaw < -0.4, "backing with left-steered wheels turns nose right (negative yaw): yaw=${p.yaw}")
        assertTrue(p.x > 15.0, "rear axle backs toward left (+x): x=${p.x}")
        assertTrue(p.reversing && !p.braking, "HUD flags reverse driving without braking light while moving backward")
    }

    @Test
    fun `reverse gear reaches realistic bounded speed and does not spin up like forward drive`() {
        val (sim, p) = solo()
        p.x = 0.0; p.z = 0.0; p.yaw = 0.0; p.vx = 0.0; p.vz = 0.0
        sim.keyDown("KeyS", false)
        var minVz = 0.0
        repeat(480) {
            sim.drive(p, 1.0 / 120.0)
            p.x = 0.0; p.z = 0.0
            minVz = minOf(minVz, p.vz)
        }
        assertTrue(minVz in -448.0..(-360.0), "reverse top speed bounded around ~30 km/h (~420 u/s), got minVz=$minVz")
        assertTrue(p.vz < -350.0 && p.vz > -450.0, "sustained reverse speed stays near reverse limit, vz=${p.vz}")
        assertTrue(p.reversing)
    }

    @Test
    fun `forward braking transitions into reverse with zero velocity sign chatter`() {
        val (sim, p) = solo()
        p.x = 0.0; p.z = 0.0; p.yaw = 0.0; p.vx = 0.0; p.vz = 400.0
        sim.keyDown("KeyS", false)
        var crossed = -1
        var flipsAfter = 0
        var prevVz = 400.0
        repeat(300) { i ->
            sim.drive(p, 1.0 / 120.0)
            p.x = 0.0; p.z = 0.0
            if (prevVz > 0.0 && p.vz <= 0.0 && crossed < 0) crossed = i
            if (crossed >= 0 && i > crossed + 2 && p.vz.sign != prevVz.sign && abs(p.vz) > 2.0) flipsAfter++
            prevVz = p.vz
        }
        assertTrue(crossed in 20..45, "brakes from 400 u/s to stop in ~0.28s before reverse engages: tick=$crossed")
        assertEquals(0, flipsAfter, "no gear chattering oscillations between reverse and forward once backing")
        assertTrue(p.vz < -100.0)
    }

    @Test
    fun `AI nose against arena wall backs into interior and stays contained`() {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.PLAYING)
        sim.ready = 0.0
        val ai = sim.cars[0] // non-player AI car
        for (q in sim.cars) q.active = q === ai
        ai.x = 0.0; ai.z = 1025.0; ai.yaw = 0.0; ai.vx = 0.0; ai.vz = 0.0; ai.hp = 100.0
        ai.target = null; ai.seek = 0.0
        var minR = hypot(ai.x, ai.z)
        var maxHullVertexR = 0.0
        repeat(360) {
            sim.solve(1.0 / 120.0)
            ai.hp = 100.0
            minR = minOf(minR, hypot(ai.x, ai.z))
            for (pt in ai.hull) maxHullVertexR = maxOf(maxHullVertexR, hypot(ai.x + pt[0], ai.z + pt[1]))
        }
        assertTrue(minR < 1025.0 - 120.0, "wedged AI reverses well into interior space (minR=$minR)")
        assertTrue(maxHullVertexR <= 1148.5, "recovering AI never leaves arena ring ($maxHullVertexR)")
    }
}
