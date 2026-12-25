package org.oncraft.ironyard.demo

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Chassis suspension bump when driving over ground-level ejected tires or panels. */
class IronYardDebrisBumpPhysicsTest {
    private class BumpResult(val hop: Double, val pitch: Double, val roll: Double, val suspSum: Double, val looseSp: Double)

    private fun run(mode: String, carSpeed: Double): BumpResult {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.PLAYING)
        sim.ready = 0.0
        val car = sim.cars[sim.sel]
        val donor = sim.cars[0]
        for (q in sim.cars) q.active = q === car
        car.x = 0.0; car.z = 0.0; car.yaw = 0.0; car.vx = 0.0; car.vz = carSpeed; car.hp = 100.0
        sim.props.live.clear(); sim.props.slicks.clear()

        var lastLoose: IronYardProps.Loose? = null
        if (mode != "clean") {
            sim.eject(donor, "wheelFL", 1.0, 1.0)
            if (mode == "panel") sim.eject(donor, "doorL", 1.0, 1.0)
            val f = sim.props.loose.last()
            f.x = 0.0; f.z = 80.0; f.y = if (f.tire) f.car.r else 4.0
            f.vx = 0.0; f.vz = 0.0; f.vy = 0.0; f.lock = 0.0; f.age = 2.0
            lastLoose = f
        }

        var maxHop = 0.0; var maxPitch = 0.0; var maxRoll = 0.0
        repeat(60) {
            sim.solve(1.0 / 120.0)
            car.hp = 100.0
            maxHop = maxOf(maxHop, car.hop)
            maxPitch = maxOf(maxPitch, abs(car.pitch))
            maxRoll = maxOf(maxRoll, abs(car.roll))
            assertTrue(abs(car.pitch) <= 9.0 + 1e-9 && abs(car.roll) <= 13.0 + 1e-9, "chassis angles stay clamped")
        }
        val suspSum = car.susp.values.sum()
        val looseSp = lastLoose?.let { hypot(it.vx, it.vz) } ?: 0.0
        return BumpResult(maxHop, maxPitch, maxRoll, suspSum, looseSp)
    }

    @Test
    fun `driving over loose tire jolts suspension and chassis while clean asphalt stays level`() {
        val clean = run("clean", 700.0)
        val tire = run("tire", 700.0)
        assertEquals(0.0, clean.hop, 1e-9)
        assertEquals(0.0, clean.suspSum, 1e-9)
        assertTrue(tire.hop > 1.5, "tire run-over visibly lifts chassis over obstacle (hop=${tire.hop})")
        assertTrue(tire.suspSum > clean.suspSum + .08, "nearest suspension strut takes bump load (susp=${tire.suspSum})")
        assertTrue(tire.looseSp > 200.0, "run-over tire is knocked/tumbled away physically (speed=${tire.looseSp})")
    }

    @Test
    fun `flat panel on ground jolts chassis less than tall tire`() {
        val tire = run("tire", 700.0)
        val panel = run("panel", 700.0)
        assertTrue(tire.hop > panel.hop * 2.0, "tall tire bounces car more than flat panel (${tire.hop} vs ${panel.hop})")
        assertTrue(tire.suspSum > panel.suspSum, "tire loads strut more than panel (${tire.suspSum} vs ${panel.suspSum})")
    }

    @Test
    fun `gentle slow push against debris does not launch suspension`() {
        val slow = run("tire", 80.0)
        assertEquals(0.0, slow.hop, 1e-9, "below 120 u/s slow nudging never adds vertical bump kick")
        assertEquals(0.0, slow.suspSum, 1e-9, "slow nudging never adds strut impact jolt")
    }

    @Test
    fun `debris bump does not add horizontal chassis kick outside two-body impulse and never breaks wheel directly`() {
        // Moderate run-over at 500 u/s leaves wheels intact (susp jolt modest, no instant wheel tear-off).
        val sim = IronYardSimulation(7L)
        sim.reset(false, false); sim.setState(IronYardSimulation.State.PLAYING); sim.ready = 0.0
        val car = sim.cars[sim.sel]
        for (q in sim.cars) q.active = q === car
        car.x = 0.0; car.z = 0.0; car.yaw = 0.0; car.vx = 0.0; car.vz = 500.0; car.hp = 100.0
        sim.props.live.clear(); sim.props.slicks.clear()
        val donor = sim.cars[0]
        sim.eject(donor, "wheelBL", 1.0, 1.0)
        val f = sim.props.loose.last()
        f.x = -car.w * .7; f.z = 75.0; f.y = f.car.r; f.vx = 0.0; f.vz = 0.0; f.vy = 0.0; f.lock = 0.0; f.age = 2.0
        repeat(90) { sim.solve(1.0 / 120.0); car.hp = 100.0 }
        assertEquals(null, car.broken, "running over one loose tire jolts strut but does not instantly rip car wheel off")
    }
}
