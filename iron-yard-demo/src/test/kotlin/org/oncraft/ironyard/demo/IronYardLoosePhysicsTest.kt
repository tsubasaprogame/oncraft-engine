package org.oncraft.ironyard.demo

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Two-body collision physics of detached parts / loose debris (`props.loose`). */
class IronYardLoosePhysicsTest {
    private fun scenario(): Triple<IronYardSimulation, IronYardCar, IronYardProps.Loose> {
        val sim = IronYardSimulation(8L)
        sim.reset(false, false)
        val donor = sim.cars[1]
        val target = sim.cars[2]
        for (q in sim.cars) q.active = q === target
        donor.x = 0.0; donor.z = 0.0; donor.yaw = Math.PI / 2
        donor.vx = 0.0; donor.vz = 0.0; donor.hp = 100.0
        target.x = 350.0; target.z = 0.0; target.yaw = 0.0
        target.vx = 0.0; target.vz = 0.0; target.hp = 100.0
        sim.setState(IronYardSimulation.State.PAUSED)
        sim.props.live.clear()
        sim.props.bits.clear()
        sim.props.blasts.clear()
        sim.props.slicks.clear()
        sim.eject(donor, "wheelFL", 1.2, 1.0)
        val f = sim.props.loose.last()
        return Triple(sim, target, f)
    }

    private fun fireAt(targetXStart: Double, speed: Double, f: IronYardProps.Loose) {
        f.x = targetXStart; f.z = 0.0; f.y = 26.0 // airborne (above ground friction)
        f.vx = speed; f.vz = 0.0; f.vy = 0.0
        f.lock = 0.0; f.age = 0.3
    }

    @Test
    fun `flying wheel rebounds off outer hull face and never penetrates into car box`() {
        val (sim, target, f) = scenario()
        fireAt(140.0, 700.0, f)
        var maxFx = f.x
        repeat(90) {
            sim.solve(1.0 / 120.0)
            maxFx = maxOf(maxFx, f.x)
        }
        // Left box edge of target including part radius: center 350 - (w + rad) ~ 281.
        assertTrue(maxFx < target.x - target.w, "loose must bounce off outer side face, not enter hull (maxFx=$maxFx, edge=${target.x - target.w})")
        assertTrue(f.x < target.x - target.w, "loose ends outside hull on impact side, got ${f.x}")
    }

    @Test
    fun `debris impulse and damage scale with impact speed and stay modest`() {
        fun runAt(speed: Double): Pair<Double, Double> {
            val (sim, target, f) = scenario()
            fireAt(140.0, speed, f)
            var peakVx = 0.0
            repeat(90) {
                sim.solve(1.0 / 120.0)
                peakVx = maxOf(peakVx, target.vx)
            }
            return (100.0 - target.hp) to peakVx
        }
        val (lossSlow, pushSlow) = runAt(350.0)
        val (lossFast, pushFast) = runAt(1100.0)
        assertEquals(0.0, lossSlow, 1e-6, "slow 25 km/h wheel hit stays cosmetic")
        assertTrue(lossFast > 0.5 && lossFast < 15.0, "fast 79 km/h wheel dent is real but modest, got $lossFast HP")
        assertTrue(pushFast > pushSlow * 2.5, "chassis push scales with impact momentum: slow=$pushSlow fast=$pushFast")
    }

    @Test
    fun `impact conserves horizontal linear momentum and creates no kinetic energy`() {
        val (sim, target, f) = scenario()
        fireAt(250.0, 600.0, f)
        // Step until collision lock engages (one fresh impact happened this tick).
        var found = false
        repeat(60) {
            if (found) return@repeat
            val pxBefore = target.m * target.vx + f.mass * f.vx
            val keBefore = 0.5 * target.m * (target.vx * target.vx + target.vz * target.vz) +
                0.5 * f.mass * (f.vx * f.vx + f.vz * f.vz)
            sim.solve(1.0 / 120.0)
            if (f.lock > .13) {
                found = true
                val pxAfter = target.m * target.vx + f.mass * f.vx
                val keAfter = 0.5 * target.m * (target.vx * target.vx + target.vz * target.vz) +
                    0.5 * f.mass * (f.vx * f.vx + f.vz * f.vz)
                // In PAUSED state drive() only damps target velocity slightly between drive() and
                // loose loop (few % per tick); allow small drag tolerance, forbid momentum creation.
                assertTrue(pxAfter <= pxBefore + 1.0, "no excess forward momentum created: $pxBefore -> $pxAfter")
                assertTrue(abs(pxAfter - pxBefore) < pxBefore * .25 + 5.0, "impulse conserved within drag bound: $pxBefore vs $pxAfter")
                assertTrue(keAfter <= keBefore + 1e-6, "inelastic bounce must not create kinetic energy: $keBefore -> $keAfter")
            }
        }
        assertTrue(found, "scenario produced a fresh loose-car impact")
        assertTrue(target.vx > 0.0, "target was pushed away from the incoming wheel direction")
        assertTrue(f.vx < 0.0, "wheel bounced back in -x direction, got ${f.vx}")
    }

    @Test
    fun `freshly ejected part hits nearby rival immediately while skipping donor car grace`() {
        val sim = IronYardSimulation(8L)
        sim.reset(false, false)
        val donor = sim.cars[1]
        val rival = sim.cars[2]
        for (q in sim.cars) q.active = q === donor || q === rival
        donor.hp = 100.0; rival.hp = 100.0
        sim.setState(IronYardSimulation.State.PAUSED)
        sim.props.live.clear()
        sim.props.bits.clear()

        // Place rival directly adjacent to donor's left side, then eject doorL outward at high speed.
        donor.x = 0.0; donor.z = 0.0; donor.yaw = 0.0
        donor.vx = 0.0; donor.vz = 0.0
        rival.x = -155.0; rival.z = 0.0; rival.yaw = 0.0
        rival.vx = 0.0; rival.vz = 0.0
        sim.eject(donor, "doorL", 2.2, 1.0)
        val f = sim.props.loose.last()
        // Part starts 60u from rival's outer face moving into it at age 0.05s; first contact
        // happens ~10 ticks later at f.age < 0.17 (inside the old global 0.17s blind window).
        f.x = -15.0; f.z = 0.0; f.y = 26.0
        f.vx = -700.0; f.vz = 0.0; f.vy = 0.0
        f.age = 0.05; f.lock = 0.0
        var ageAtHit = -1.0
        repeat(40) {
            if (ageAtHit < 0.0) {
                sim.solve(1.0 / 120.0)
                if (rival.vx < -0.5 || f.lock > 0.05) ageAtHit = f.age
            }
        }
        assertTrue(ageAtHit in 0.0..0.17, "rival hit while f.age < 0.17 (got ageAtHit=$ageAtHit)")
        assertEquals(0.0, donor.vx, 0.0, "donor car untouched by its own freshly ejected part during grace window")
    }

    @Test
    fun `crash bench 81 contacts unaffected by loose collision physics`() {
        val sim = IronYardSimulation()
        assertTrue(sim.bench(false).isEmpty())
        assertEquals(81, sim.labPass)
    }
}
