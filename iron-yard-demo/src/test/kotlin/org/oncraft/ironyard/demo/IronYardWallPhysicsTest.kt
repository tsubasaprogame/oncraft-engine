package org.oncraft.ironyard.demo

import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Circular arena wall impact, rebound, containment and boost interruption contracts. */
class IronYardWallPhysicsTest {
    private fun setupCar(): Pair<IronYardSimulation, IronYardCar> {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.PLAYING)
        sim.ready = 0.0
        val c = sim.cars[sim.sel]
        for (q in sim.cars) q.active = q === c
        c.hp = 100.0; c.turn = 0.0
        return sim to c
    }

    @Test
    fun `head-on wall damage grows with speed and rebounds car inward with low restitution`() {
        fun hitSpeed(v0: Double): Triple<Double, Double, Double> {
            val (sim, c) = setupCar()
            c.x = 0.0; c.z = 950.0; c.yaw = 0.0; c.vx = 0.0; c.vz = v0
            var minVz = 0.0
            var maxVertexR = 0.0
            repeat(120) {
                sim.solve(1.0 / 120.0)
                minVz = minOf(minVz, c.vz)
                for (pt in c.hull) maxVertexR = maxOf(maxVertexR, hypot(c.x + pt[0], c.z + pt[1]))
            }
            return Triple(100.0 - c.hp, minVz, maxVertexR)
        }
        val (loss400, reb400, r400) = hitSpeed(400.0)
        val (loss700, reb700, r700) = hitSpeed(700.0)
        val (loss1000, reb1000, r1000) = hitSpeed(1000.0)
        assertTrue(loss400 in 1.5..6.0 && loss700 > loss400 + 2.0 && loss1000 > loss700 + 3.0,
            "wall damage monotonic in speed: $loss400 / $loss700 / $loss1000")
        assertTrue(reb400 < 0.0 && reb1000 < 0.0, "wall rebounds car back inward (minVz $reb400 / $reb1000)")
        assertTrue(kotlin.math.abs(reb1000) < loss1000 * 12.0, "concrete wall restitution stays low (crumple, not pinball)")
        assertTrue(r1000 <= 1148.5 && r700 <= 1148.5 && r400 <= 1148.5,
            "all hull vertices stay inside 1148 wall ring ($r400, $r700, $r1000)")
    }

    @Test
    fun `shallow wall graze keeps nitro alive while direct hard wall slam cuts boost`() {
        // Smooth parallel follow of the circular wall (steer along local tangent, slight
        // 2 deg inward bias) with W + Shift held: side brushes must NOT shut off nitro.
        val (sim, c) = setupCar()
        c.x = 0.0; c.z = 1055.0; c.yaw = Math.PI / 2
        c.vx = 700.0; c.vz = 0.0
        c.nos = 100.0
        sim.keyDown("KeyW", false)
        sim.keyDown("ShiftLeft", false)
        var boostTicks = 0
        var maxVertexR = 0.0
        repeat(120) {
            // Aim along circle tangent (+x at (0, +z)) with slight 2 deg inward component.
            val r = hypot(c.x, c.z)
            val inwardX = -c.x / r; val inwardZ = -c.z / r
            val tangX = inwardZ; val tangZ = -inwardX // tangent direction of motion
            val inwardAng = Math.atan2(inwardX, inwardZ)
            val tangAng = Math.atan2(tangX, tangZ)
            // Keep velocity roughly parallel to tangent (mimics steering along wall).
            val spd = maxOf(700.0, hypot(c.vx, c.vz))
            val targetYaw = tangAng + inwardAng * 0.0 // tangent yaw
            c.yaw = targetYaw - 0.03 // 0.03 rad ~1.7 deg inward nose bias
            c.vx = spd * kotlin.math.sin(c.yaw); c.vz = spd * kotlin.math.cos(c.yaw)
            sim.solve(1.0 / 120.0)
            if (c.boost) boostTicks++
            for (pt in c.hull) maxVertexR = maxOf(maxVertexR, hypot(c.x + pt[0], c.z + pt[1]))
        }
        sim.keyUp("KeyW"); sim.keyUp("ShiftLeft")
        assertTrue(boostTicks > 70, "shallow wall graze should not shut off nitro boost: boostTicks=$boostTicks")
        assertTrue(maxVertexR <= 1148.5, "grazing car stays inside arena ($maxVertexR)")

        // Direct perpendicular wall slam with boost held: normal velocity ~700 into wall.
        val (sim2, c2) = setupCar()
        c2.x = 0.0; c2.z = 960.0; c2.yaw = 0.0; c2.vx = 0.0; c2.vz = 700.0
        c2.nos = 100.0
        sim2.keyDown("KeyW", false)
        sim2.keyDown("ShiftLeft", false)
        var sawBoostBefore = false
        var cutOnWall = false
        repeat(60) {
            sim2.solve(1.0 / 120.0)
            if (c2.boost) sawBoostBefore = true
            if (sawBoostBefore && !c2.boost && c2.rearm > 0.4) cutOnWall = true
        }
        sim2.keyUp("KeyW"); sim2.keyUp("ShiftLeft")
        assertTrue(sawBoostBefore && cutOnWall, "direct 700 u/s wall slam cuts nitro and triggers rearm cooldown")
    }
}
