package org.oncraft.ironyard.demo

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Coulomb handbrake model, tire friction circle and trail-braking weight transfer. */
class IronYardBrakingPhysicsTest {
    private fun solo(state: IronYardSimulation.State = IronYardSimulation.State.PLAYING): Pair<IronYardSimulation, IronYardCar> {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(state)
        sim.ready = 0.0
        val c = sim.cars[sim.sel]
        for (q in sim.cars) q.active = q === c
        c.x = 0.0; c.z = 0.0; c.yaw = 0.0; c.vx = 0.0; c.vz = 900.0; c.turn = 0.0; c.hp = 100.0
        return sim to c
    }

    private fun stopRun(keys: List<String>, oil: Boolean = false): Triple<Double, Double, Double> {
        val (sim, c) = solo()
        for (k in keys) sim.keyDown(k, false)
        if (oil) {
            sim.props.spill(0.0, 0.0)
            sim.time += 5.0
        }
        val z0 = c.z
        var t = 0
        for (i in 1..1200) {
            sim.drive(c, 1.0 / 120.0)
            t = i
            if (oil) { c.x = 0.0; c.z = z0 } // keep on oil slick patch
            if (hypot(c.vx, c.vz) < 5.0) break
        }
        for (k in keys) sim.keyUp(k)
        return Triple(t / 120.0, hypot(c.vx, c.vz - 0.0).let { abs(c.z - z0) }, abs(c.pitch))
    }

    @Test
    fun `handbrake alone stops weaker than service brake with linear bite and clean stop`() {
        val (tS, dS, _) = stopRun(listOf("KeyS"))
        val (tHb, dHb, pitchHb) = stopRun(listOf("Space"))
        assertTrue(tHb > tS + 0.06 && tHb < 0.9, "rear-only handbrake stops slower than 4-wheel S: hb=$tHb s=$tS")
        assertTrue(dHb > dS + 20.0, "handbrake stopping distance exceeds S ($dHb vs $dS)")
        assertTrue(pitchHb > 2.4, "handbrake still pitches nose forward under load ($pitchHb)")

        // Hold Space well past standstill: Coulomb brake never reverses into backward roll.
        val (sim, c) = solo()
        sim.keyDown("Space", false)
        repeat(240) { sim.drive(c, 1.0 / 120.0) }
        assertTrue(abs(c.vz) < 2.0 && abs(c.vx) < 2.0, "locked rear wheels hold car stationary, vz=${c.vz}")
    }

    @Test
    fun `service brake plus handbrake shares tire friction limit and never brakes harder than S alone`() {
        val (tS, dS, _) = stopRun(listOf("KeyS"))
        val (tBoth, dBoth, _) = stopRun(listOf("KeyS", "Space"))
        assertEquals(tS, tBoth, 1e-9, "S+Space braking time identical to S alone")
        assertEquals(dS, dBoth, 1e-6, "S+Space distance identical to S alone")
    }

    @Test
    fun `oil slick reduces handbrake friction bite and full wheel-coverage oil weakens it more`() {
        val (tDry, _, _) = stopRun(listOf("Space"))
        val (tOilCenterPuddle, _, _) = stopRun(listOf("Space"), oil = true)
        assertTrue(tOilCenterPuddle > tDry + 0.04,
            "oil puddle under middle chassis partially weakens rear handbrake bite ($tOilCenterPuddle vs $tDry)")

        // Wide slick covering both axles and all lateral sample points: strong handbrake slip.
        val sim = IronYardSimulation(7L)
        sim.reset(false, false); sim.setState(IronYardSimulation.State.PLAYING); sim.ready = 0.0
        val c = sim.cars[sim.sel]
        for (q in sim.cars) q.active = q === c
        c.x = 0.0; c.z = 0.0; c.yaw = 0.0; c.vx = 0.0; c.vz = 900.0; c.hp = 100.0
        sim.props.slicks += IronYardProps.Slick(88, 0.0, 0.0, sim.time - 10.0, 130.0)
        sim.keyDown("Space", false)
        var nFull = 0
        for (i in 1..1200) {
            sim.drive(c, 1.0 / 120.0)
            c.x = 0.0; c.z = 0.0
            nFull = i
            if (kotlin.math.hypot(c.vx, c.vz) < 5.0) break
        }
        sim.keyUp("Space")
        val tFullOil = nFull / 120.0
        assertTrue(tFullOil > tOilCenterPuddle + 0.05,
            "wide oil slick under wheels weakens handbrake more than partial center puddle ($tFullOil vs $tOilCenterPuddle)")
        assertTrue(tFullOil > tDry + 0.2)
    }

    @Test
    fun `handbrake with throttle initiates tighter drift turn than grip cornering`() {
        fun turnRun(keys: List<String>): Triple<Double, Double, Double> {
            val (sim, c) = solo()
            for (k in keys) sim.keyDown(k, false)
            var sumYaw = 0.0
            var maxSlip = 0.0
            repeat(120) {
                val y0 = c.yaw
                sim.drive(c, 1.0 / 120.0)
                sumYaw += c.yaw - y0
                val fx = kotlin.math.sin(c.yaw); val fz = kotlin.math.cos(c.yaw)
                val fwd = c.vx * fx + c.vz * fz
                val lat = c.vx * fz - c.vz * fx
                if (hypot(fwd, lat) > 50.0) maxSlip = maxOf(maxSlip, abs(Math.toDegrees(atan2(lat, abs(fwd)))))
            }
            for (k in keys) sim.keyUp(k)
            return Triple(Math.toDegrees(sumYaw), maxSlip, hypot(c.vx, c.vz))
        }
        val (yawGrip, slipGrip, _) = turnRun(listOf("KeyW", "KeyA"))
        val (yawHb, slipHb, spHb) = turnRun(listOf("KeyW", "Space", "KeyA"))
        assertTrue(yawHb > yawGrip + 8.0, "handbrake turn rotates nose further ($yawHb vs $yawGrip deg)")
        assertTrue(slipHb > slipGrip + 20.0, "handbrake turn builds much larger slip angle ($slipHb vs $slipGrip deg)")
        assertTrue(spHb < 400.0, "handbrake scrub keeps speed low enough for drift control ($spHb)")
    }

    @Test
    fun `trail braking with S and steering boosts front bite yaw rate during rolling phase`() {
        val (sim, c) = solo()
        c.vz = 875.0
        sim.keyDown("KeyS", false)
        sim.keyDown("KeyA", false)
        var peakYawRate = 0.0
        repeat(54) { // first 0.45s of rolling brake phase
            val y0 = c.yaw
            sim.drive(c, 1.0 / 120.0)
            peakYawRate = maxOf(peakYawRate, abs(c.yaw - y0) * 120.0)
        }
        assertTrue(peakYawRate in 2.5..3.4, "trail braking yaw rate boosted by front load transfer ($peakYawRate rad/s)")

        // Straight S braking with no steer has zero yaw rate.
        val (sim2, c2) = solo()
        c2.vz = 875.0
        sim2.keyDown("KeyS", false)
        var maxTurn = 0.0
        repeat(54) {
            val y0 = c2.yaw
            sim2.drive(c2, 1.0 / 120.0)
            maxTurn = maxOf(maxTurn, abs(c2.yaw - y0))
        }
        assertEquals(0.0, maxTurn, 1e-12, "straight S braking produces zero yaw")
    }
}
