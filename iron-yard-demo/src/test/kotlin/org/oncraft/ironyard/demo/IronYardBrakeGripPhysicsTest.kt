package org.oncraft.ironyard.demo

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Braking grip demand: lateral imbalance pull toward stronger wheel and rear brake slip. */
class IronYardBrakeGripPhysicsTest {

    private fun rig(tires: Map<String, Double> = emptyMap()): Pair<IronYardSimulation, IronYardCar> {
        val sim = IronYardSimulation(29L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.PLAYING)
        sim.ready = 0.0
        sim.dry = true
        val c = sim.cars[sim.sel]
        for (q in sim.cars) q.active = q === c
        c.x = 0.0; c.z = 0.0; c.yaw = 0.0; c.vx = 0.0; c.vz = 700.0; c.hp = 100.0; c.turn = 0.0
        for ((k, v) in tires) c.tires[k] = v
        return sim to c
    }

    private fun brakeYaw(tires: Map<String, Double>, seconds: Double = .6): Double {
        val (sim, c) = rig(tires)
        sim.keyDown("KeyS", false)
        repeat((seconds * 120).toInt()) {
            sim.drive(c, 1.0 / 120.0)
            c.x = 0.0; c.z = 0.0
        }
        return Math.toDegrees(c.yaw)
    }

    @Test
    fun `uniform and healthy tires keep straight S braking yaw exactly zero`() {
        assertEquals(0.0, brakeYaw(emptyMap(), .8), 1e-12, "healthy straight S yaw exact zero")
        assertEquals(0.0, brakeYaw(mapOf("FL" to .5, "FR" to .5, "BL" to .5, "BR" to .5), .8), 1e-12,
            "uniformly worn tires still brake straight with zero pull")
    }

    @Test
    fun `uneven tire pressure under S pulls nose toward better gripping side symmetrically`() {
        val leftStrongF = brakeYaw(mapOf("FL" to 1.0, "FR" to .35))
        val rightStrongF = brakeYaw(mapOf("FL" to .35, "FR" to 1.0))
        assertTrue(leftStrongF > 3.0, "stronger left front brakes harder and pulls nose left (+yaw): $leftStrongF deg")
        assertTrue(rightStrongF < -3.0, "stronger right front pulls nose right (-yaw): $rightStrongF deg")
        assertEquals(-leftStrongF, rightStrongF, .2, "mirror tire imbalance gives mirror braking yaw")

        val leftStrongR = brakeYaw(mapOf("BL" to 1.0, "BR" to .25))
        assertTrue(leftStrongR > 1.0, "rear-only imbalance also pulls braking nose left: $leftStrongR deg")
        assertTrue(abs(leftStrongR) < abs(leftStrongF) * .75, "front axle imbalance weighs more than rear under braking ($leftStrongR vs $leftStrongF)")
    }

    @Test
    fun `braking pull is much stronger than coasting passive pull for same tire imbalance`() {
        val tires = mapOf("FL" to 1.0, "FR" to .3, "BL" to 1.0, "BR" to .4)
        val braked = brakeYaw(tires, .45)
        val (simC, coast) = rig(tires)
        repeat(54) { simC.drive(coast, 1.0 / 120.0); coast.x = 0.0; coast.z = 0.0 }
        val coastYaw = abs(Math.toDegrees(coast.yaw))
        assertTrue(abs(braked) > coastYaw + 1.5, "active braking grip pull dominates passive coasting pull ($braked vs $coastYaw)")
    }

    @Test
    fun `flat rear tires hold lateral slide worse under braking than on healthy rear`() {
        fun residualLateral(tires: Map<String, Double>): Double {
            val (sim, c) = rig(tires)
            c.vx = 220.0
            sim.keyDown("KeyS", false)
            repeat(18) { // 0.15s braking window before speed collapses
                sim.drive(c, 1.0 / 120.0)
                c.x = 0.0; c.z = 0.0
            }
            return abs(c.vx * kotlin.math.cos(c.yaw) - c.vz * kotlin.math.sin(c.yaw))
        }
        val rearFlatBrake = residualLateral(mapOf("BL" to .12, "BR" to .12))
        val healthyBrake = residualLateral(emptyMap())
        assertTrue(rearFlatBrake > healthyBrake + 15.0,
            "flat rear tires retain noticeably more lateral slide under braking ($rearFlatBrake vs $healthyBrake)")
    }

    @Test
    fun `handbrake on flat rear tires also loses lateral bite and pull vanishes after stop`() {
        val (sim, c) = rig(mapOf("BL" to .12, "BR" to .12))
        c.vx = 200.0
        sim.keyDown("Space", false)
        repeat(24) { sim.drive(c, 1.0 / 120.0); c.x = 0.0; c.z = 0.0 }
        val latBrakeHb = abs(c.vx * kotlin.math.cos(c.yaw) - c.vz * kotlin.math.sin(c.yaw))
        assertTrue(latBrakeHb > 20.0, "handbrake on flat rear still slides sideways meaningfully ($latBrakeHb)")

        sim.keyUp("Space")
        c.hp = 100.0; c.tires["BL"] = .3; c.tires["BR"] = 1.0
        repeat(360) { sim.drive(c, 1.0 / 120.0); c.x = 0.0; c.z = 0.0 }
        assertTrue(hypotFinite(c.vx, c.vz) < 5.0 && abs(c.yaw).isFinite(), "car settles cleanly to rest after braking pull")
        val ySettled = c.yaw
        repeat(60) { sim.drive(c, 1.0 / 120.0) }
        assertEquals(ySettled, c.yaw, 1e-12, "stationary car with keys released has zero braking yaw")
    }

    private fun hypotFinite(a: Double, b: Double) = kotlin.math.hypot(a, b)
}
