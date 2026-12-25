package org.oncraft.ironyard.demo

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Rear-wing aerodynamic downforce (v^2 load), wing loss consequences and HUD warning. */
class IronYardWingAeroPhysicsTest {

    private fun rig(wingOpt: Int): Pair<IronYardSimulation, IronYardCar> {
        val sim = IronYardSimulation(31L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.PLAYING)
        sim.ready = 0.0
        sim.dry = true
        val p = sim.cars[sim.sel]
        for (q in sim.cars) q.active = q === p
        sim.fit(p, 7, wingOpt)
        p.x = 0.0; p.z = 0.0; p.yaw = 0.0; p.hp = 100.0
        p.vx = 0.0; p.vz = 0.0
        return sim to p
    }

    private fun latSpeed(p: IronYardCar): Double =
        abs(p.vx * cos(p.yaw) - p.vz * sin(p.yaw))

    private fun lateralRemainder(sim: IronYardSimulation, p: IronYardCar, vz0: Double, vx0: Double, seconds: Double): Double {
        p.vx = vx0; p.vz = vz0
        repeat((seconds * 120).toInt()) { sim.drive(p, 1.0 / 120.0) }
        return latSpeed(p)
    }

    @Test
    fun `wing downforce scales with speed squared and improves lateral bite at high speed`() {
        val (simA, a) = rig(9)
        val (simB, b) = rig(0)
        assertEquals(1.0, a.setup.wing, 1e-9)
        assertEquals(0.0, b.setup.wing, 1e-9)

        val highA = lateralRemainder(simA, a, 880.0, 200.0, .15)
        val highB = lateralRemainder(simB, b, 880.0, 200.0, .15)
        val lowA = lateralRemainder(simA, a, 200.0, 200.0, .15)
        val lowB = lateralRemainder(simB, b, 200.0, 200.0, .15)
        val diffHigh = highB - highA
        val diffLow = lowB - lowA

        assertTrue(diffHigh > 8.0, "full wing removes noticeably more lateral speed at high speed: $highA vs $highB (diff $diffHigh)")
        assertTrue(diffHigh > diffLow * 3.0, "downforce effect grows much stronger with speed (v^2): diffHigh=$diffHigh diffLow=$diffLow")
    }

    @Test
    fun `ejecting spoiler at speed sheds mass and loses rear downforce immediately`() {
        val (simA, a) = rig(9)
        val (simB, b) = rig(9)
        val massBefore = b.m
        simB.eject(b, "mod_spoiler", 4.0, 1.0)
        assertTrue(b.parts["mod_spoiler"]!!.free, "spoiler part is detached by eject")
        assertTrue(b.m < massBefore, "ejected spoiler also sheds live mass (${b.m} < $massBefore)")

        val latA = lateralRemainder(simA, a, 880.0, 250.0, .18)
        val latB = lateralRemainder(simB, b, 880.0, 250.0, .18)
        assertTrue(latB > latA + 8.0, "wingless car slides sideways much longer after losing spoiler: $latB vs $latA")
    }

    @Test
    fun `off wing gives zero downforce and rear wing adds yaw damping at speed`() {
        val (simOff, off) = rig(9)
        off.parts["mod_spoiler"]!!.off = true
        val (simZero, zero) = rig(0)
        val latOff = lateralRemainder(simOff, off, 880.0, 200.0, .15)
        val latZero = lateralRemainder(simZero, zero, 880.0, 200.0, .15)
        assertEquals(latZero, latOff, .5, "off (hidden) wing produces no downforce: $latOff vs $latZero")

        fun spinTravel(wingOpt: Int, vz0: Double): Double {
            val (sim, p) = rig(wingOpt)
            p.vx = 0.0; p.vz = vz0; p.turn = 3.5
            var travel = 0.0
            repeat(120) {
                travel += abs(p.turn) / 120.0
                sim.drive(p, 1.0 / 120.0)
            }
            return travel
        }
        val highWing = spinTravel(9, 900.0)
        val highBare = spinTravel(0, 900.0)
        val lowWing = spinTravel(9, 120.0)
        val lowBare = spinTravel(0, 120.0)
        assertTrue(highBare > highWing + 0.15, "rear downforce damps high-speed spin travel ($highWing vs $highBare)")
        assertTrue(highBare - highWing > (lowBare - lowWing) + 0.08, "weathervane damping is a high-speed effect")
    }

    @Test
    fun `wing downforce squats tail at speed and HUD warns when wing is lost`() {
        val (simA, a) = rig(9)
        val (simB, b) = rig(0)
        simA.keys.add("KeyW")
        simB.keys.add("KeyW")
        repeat(420) {
            simA.drive(a, 1.0 / 120.0); a.x = 0.0; a.z = 0.0
            simB.drive(b, 1.0 / 120.0); b.x = 0.0; b.z = 0.0
        }
        assertTrue(a.vz > 700.0 && b.vz > 700.0, "cars reach high speed under W (${a.vz}, ${b.vz})")
        assertTrue(a.pitch < b.pitch - 0.35, "rear downforce pitches nose slightly up / tail down (${a.pitch} vs ${b.pitch})")
        assertTrue(a.pitch in -9.0..9.0 && b.pitch in -9.0..9.0)

        val presentation = IronYardPresentation(1280, 720)
        val intactHud = presentation.snapshot(simA, 1.0 / 60.0, 1, 1).ironYardHud!!
        assertFalse(intactHud.damage.contains("БЕЗ АНТИКРЫЛА"), "intact wing has no warning: ${intactHud.damage}")

        simA.eject(a, "mod_spoiler", 5.0, 1.0)
        val tornHud = presentation.snapshot(simA, 1.0 / 60.0, 1, 2).ironYardHud!!
        assertTrue(tornHud.damage.contains("БЕЗ АНТИКРЫЛА"), "torn wing is flagged in HUD: ${tornHud.damage}")

        simA.setState(IronYardSimulation.State.MENU)
        val menuHud = presentation.snapshot(simA, 1.0 / 60.0, 1, 3).ironYardHud!!
        assertFalse(menuHud.damage.contains("БЕЗ АНТИКРЫЛА"), "MENU lab never shows PLAYING wing tag")
    }
}
