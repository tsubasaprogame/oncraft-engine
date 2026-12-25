package org.oncraft.ironyard.demo

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Left-foot braking: simultaneous W + S service brake with partial throttle (PLAYING). */
class IronYardLeftFootBrakePhysicsTest {

    private fun rig(vz0: Double = 700.0, state: IronYardSimulation.State = IronYardSimulation.State.PLAYING): Pair<IronYardSimulation, IronYardCar> {
        val sim = IronYardSimulation(13L)
        sim.reset(false, false)
        sim.setState(state)
        sim.ready = 0.0
        sim.dry = true
        val c = sim.cars[sim.sel]
        for (q in sim.cars) q.active = q === c
        c.x = 0.0; c.z = 0.0; c.yaw = 0.0; c.vx = 0.0; c.vz = vz0; c.turn = 0.0; c.hp = 100.0
        return sim to c
    }

    private fun speedAfter(keys: List<String>, seconds: Double = .35, vz0: Double = 700.0, brakeHeat0: Double = 0.0): Double {
        val (sim, c) = rig(vz0)
        c.brakeHeat = brakeHeat0
        for (k in keys) sim.keyDown(k, false)
        repeat((seconds * 120).toInt()) {
            sim.drive(c, 1.0 / 120.0)
            c.x = 0.0; c.z = 0.0
        }
        return c.vx * kotlin.math.sin(c.yaw) + c.vz * kotlin.math.cos(c.yaw)
    }

    @Test
    fun `left foot braking sits between coasting and full S braking in deceleration strength`() {
        val vW = speedAfter(listOf("KeyW"))
        val vCoast = speedAfter(emptyList())
        val vLeftFoot = speedAfter(listOf("KeyW", "KeyS"))
        val vFullS = speedAfter(listOf("KeyS"))
        assertTrue(vW > vCoast + 80.0, "W pulls harder than coast: $vW vs $vCoast")
        assertTrue(vCoast > vLeftFoot + 40.0, "left foot brakes noticeably harder than coasting: $vLeftFoot vs $vCoast")
        assertTrue(vLeftFoot > vFullS + 20.0, "partial left-foot brake is gentler than full S pedal: $vLeftFoot vs $vFullS")
    }

    @Test
    fun `holding W+S to a stop holds car stationary with brake light and releasing W then reverses`() {
        val (sim, c) = rig(700.0)
        sim.keyDown("KeyW", false); sim.keyDown("KeyS", false)
        var sawBrakeLight = false
        repeat(360) {
            sim.drive(c, 1.0 / 120.0)
            c.x = 0.0; c.z = 0.0
            if (c.braking) sawBrakeLight = true
            assertTrue(c.vz >= -1.0, "left foot braking never drives car backward while W held (vz=${c.vz})")
        }
        assertTrue(sawBrakeLight, "left foot braking raises brake light flag during braking")
        assertTrue(abs(c.vz) < 2.0, "W+S held to standstill holds vehicle stationary (vz=${c.vz})")

        sim.keyUp("KeyW")
        repeat(180) { sim.drive(c, 1.0 / 120.0); c.x = 0.0; c.z = 0.0 }
        assertTrue(c.vz < -60.0 && c.reversing, "releasing W (S alone) engages normal reverse gear (vz=${c.vz})")
    }

    @Test
    fun `left foot braking does not block reverse motion or engage while reversing`() {
        val (sim, c) = rig(-200.0)
        sim.keyDown("KeyW", false); sim.keyDown("KeyS", false)
        repeat(30) { sim.drive(c, 1.0 / 120.0); c.x = 0.0; c.z = 0.0 }
        // While moving backward W+S gives ac=0 coast (no forward left-foot brake kick).
        assertTrue(c.vz < 0.0, "W+S during backward roll never forces nose backward or positive drive (vz=${c.vz})")

        val (s2, atRest) = rig(0.0)
        s2.keyDown("KeyW", false); s2.keyDown("KeyS", false)
        repeat(120) { s2.drive(atRest, 1.0 / 120.0); atRest.x = 0.0; atRest.z = 0.0 }
        assertTrue(abs(atRest.vz) < 1.0, "from standstill W+S stays calm without self-spinning (vz=${atRest.vz})")
    }

    @Test
    fun `left foot service brake heats discs via brakeGripDemand and obeys service brake fade`() {
        val hotLeftFoot = speedAfter(listOf("KeyW", "KeyS"), .3, 800.0, brakeHeat0 = .9)
        val coldLeftFoot = speedAfter(listOf("KeyW", "KeyS"), .3, 800.0, brakeHeat0 = 0.0)
        assertTrue(hotLeftFoot > coldLeftFoot + 20.0, "overheated service brakes fade also under left-foot braking ($hotLeftFoot vs $coldLeftFoot)")

        val (simLF, lf) = rig(700.0)
        simLF.keyDown("KeyW", false); simLF.keyDown("KeyS", false)
        val (simC, cc) = rig(700.0)
        repeat(30) {
            simLF.drive(lf, 1.0 / 120.0); lf.x = 0.0; lf.z = 0.0
            simC.drive(cc, 1.0 / 120.0); cc.x = 0.0; cc.z = 0.0
        }
        assertTrue(lf.brakeHeat > cc.brakeHeat + .04, "left foot braking generates brake heat ($lf.brakeHeat vs ${cc.brakeHeat})")
    }

    @Test
    fun `MENU keeps W+S as zero throttle coast without left foot brake`() {
        val (simLF, lf) = rig(600.0, IronYardSimulation.State.MENU)
        val (simC, cc) = rig(600.0, IronYardSimulation.State.MENU)
        simLF.keyDown("KeyW", false); simLF.keyDown("KeyS", false)
        repeat(40) { simLF.drive(lf, 1.0 / 120.0); simC.drive(cc, 1.0 / 120.0) }
        assertEquals(cc.vz, lf.vz, 1e-9, "MENU W+S stays identical to zero-ac coast")
        assertTrue(!lf.braking, "MENU never lights PLAYING brake flag from left foot")
    }

    private class Corner(val meanYawRate: Double, val endSpeed: Double, val peakPitch: Double)

    private fun corner(keys: List<String>, vz0: Double = 900.0): Corner {
        val (sim, c) = rig(vz0)
        for (k in keys) sim.keyDown(k, false)
        var sumRate = 0.0; var cnt = 0; var prevYaw = c.yaw; var peakPitch = 0.0
        for (i in 0 until 54) {
            sim.drive(c, 1.0 / 120.0)
            c.x = 0.0; c.z = 0.0
            val dy = c.yaw - prevYaw; prevYaw = c.yaw
            if (i >= 12) { sumRate += abs(dy) * 120.0; cnt++ }
            peakPitch = maxOf(peakPitch, c.pitch)
        }
        return Corner(sumRate / maxOf(1, cnt), kotlin.math.hypot(c.vx, c.vz), peakPitch)
    }

    @Test
    fun `left foot turn-in bites sharper than full throttle cornering and scrubs speed`() {
        val wTurn = corner(listOf("KeyW", "KeyA"))
        val coastTurn = corner(listOf("KeyA"))
        val lfTurn = corner(listOf("KeyW", "KeyS", "KeyA"))
        assertTrue(lfTurn.meanYawRate > wTurn.meanYawRate + .15,
            "left-foot front load transfer turns sharper than W throttle cornering (${lfTurn.meanYawRate} vs ${wTurn.meanYawRate})")
        assertTrue(lfTurn.meanYawRate > coastTurn.meanYawRate + .15,
            "left-foot turn-in beats passive coasting cornering (${lfTurn.meanYawRate} vs ${coastTurn.meanYawRate})")
        assertTrue(lfTurn.endSpeed < wTurn.endSpeed - 60.0, "left-foot cornering scrubs forward speed relative to W (${lfTurn.endSpeed} vs ${wTurn.endSpeed})")
    }

    @Test
    fun `straight left foot braking has no artificial yaw and front load transfer pitches nose down`() {
        val straightYaw = corner(listOf("KeyW", "KeyS"))
        assertEquals(0.0, straightYaw.meanYawRate, 1e-12, "straight W+S without steering produces zero yaw rate")

        val coast = corner(listOf(), vz0 = 650.0)
        val lf = corner(listOf("KeyW", "KeyS"), vz0 = 650.0)
        assertTrue(lf.peakPitch > coast.peakPitch + .5, "left-foot brake load transfer dives nose forward more than coast (${lf.peakPitch} vs ${coast.peakPitch})")
    }
}
