package org.oncraft.ironyard.demo

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Coulomb tire-scrub yaw resistance and angular momentum behavior in impacts. */
class IronYardYawSpinPhysicsTest {
    private fun solo(): Pair<IronYardSimulation, IronYardCar> {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.PLAYING)
        sim.ready = 0.0
        val p = sim.cars[sim.sel]
        for (q in sim.cars) q.active = q === p
        p.x = 0.0; p.z = 0.0; p.yaw = 0.0; p.vx = 0.0; p.vz = 0.0; p.hp = 100.0
        return sim to p
    }

    private fun spinDegrees(turn0: Double, setupBlock: (IronYardCar) -> Unit = {}): Double {
        val (sim, p) = solo()
        p.turn = turn0
        setupBlock(p)
        val y0 = p.yaw
        repeat(360) {
            sim.drive(p, 1.0 / 120.0)
            assertTrue(abs(p.turn) < 10.0, "yaw rate stays finite")
        }
        return Math.toDegrees(p.yaw - y0)
    }

    @Test
    fun `hard spin impulse produces full spin-out with clean stop and tiny rub barely turns car`() {
        val smallRub = spinDegrees(.5)
        assertTrue(abs(smallRub) < 4.0, "small 0.5 rad/s rub barely turns chassis: $smallRub deg")
        val medium = spinDegrees(2.5)
        assertTrue(abs(medium) in 25.0..65.0, "medium 2.5 rad/s spin turns ~40 deg: $medium")
        val hard = spinDegrees(4.5)
        assertTrue(abs(hard) in 80.0..105.0, "hard 4.5 rad/s spin produces ~90 deg rotation: $hard")

        // Clean stop: turn reaches exact zero (Coulomb deadband, no perpetual micro-spin).
        val (sim, p) = solo()
        p.turn = 4.5
        var stopTick = -1
        repeat(360) {
            sim.drive(p, 1.0 / 120.0)
            if (stopTick < 0 && p.turn == 0.0) stopTick = it
        }
        assertTrue(stopTick in 40..200, "spin stops cleanly within 0.33..1.7s: tick=$stopTick")
        assertEquals(0.0, p.turn, 0.0)
    }

    @Test
    fun `spin resistance is weaker on oil, with worn rear suspension and while airborne`() {
        val dry = abs(spinDegrees(4.2))
        // Freshly spread oil slick at origin (age > 1.6s so full radius active).
        val simOil = IronYardSimulation(7L)
        simOil.reset(false, false)
        simOil.setState(IronYardSimulation.State.PLAYING)
        simOil.ready = 0.0
        val po = simOil.cars[simOil.sel]
        for (q in simOil.cars) q.active = q === po
        po.x = 0.0; po.z = 0.0; po.yaw = 0.0; po.vx = 0.0; po.vz = 0.0; po.turn = 4.2; po.hp = 100.0
        simOil.props.slicks += IronYardProps.Slick(99, 0.0, 0.0, simOil.time - 10.0, 90.0)
        assertEquals(1.0, simOil.props.slickAt(0.0, 0.0), 1e-9, "oil slick active at car position")
        val oy0 = po.yaw
        repeat(360) { simOil.drive(po, 1.0 / 120.0) }
        val oily = abs(Math.toDegrees(po.yaw - oy0))

        val looseRear = abs(spinDegrees(4.2) { p ->
            p.susp["BL"] = 2.2; p.susp["BR"] = 2.2
        })
        val (simAir, pAir) = solo()
        pAir.turn = 4.2
        val ay0 = pAir.yaw
        repeat(150) {
            pAir.hop = 20.0; pAir.up = 0.0 // hold airborne through spin peak
            simAir.drive(pAir, 1.0 / 120.0)
        }
        val airborne = abs(Math.toDegrees(pAir.yaw - ay0))

        assertTrue(oily > dry + 4.0, "oil reduces tire-scrub yaw torque so spin lasts longer ($oily vs $dry)")
        assertTrue(looseRear > dry + 5.0, "worn rear suspension reduces scrub and spins further ($looseRear vs $dry)")
        assertTrue(airborne > dry * 2.0, "airborne chassis has much lower tire scrub ($airborne vs $dry)")
    }

    @Test
    fun `center of mass T-bone translates without yaw while corner T-bone spins car strongly`() {
        fun impact(zFrac: Double): Pair<Double, Double> {
            val sim = IronYardSimulation(7L)
            sim.reset(false, false)
            sim.setState(IronYardSimulation.State.PLAYING)
            sim.ready = 0.0
            val v = sim.cars[sim.sel]
            val h = sim.cars[0]
            for (q in sim.cars) q.active = q === v || q === h
            val pz = zFrac * v.l
            v.x = 0.0; v.z = 0.0; v.yaw = 0.0; v.vx = 0.0; v.vz = 0.0; v.turn = 0.0; v.hp = 100.0
            h.x = -(h.w + v.w); h.z = pz; h.yaw = 0.0; h.vx = 900.0; h.vz = 0.0; h.turn = 0.0; h.hp = 100.0
            sim.time = 10.0
            // Point (v.w, pz) lies on victim's left hull face and on hitter's front bumper face (uz = 0).
            sim.contact(v, h, -1.0, 0.0, v.w, pz)
            val vAfter = Math.hypot(v.vx, v.vz)
            val y0 = v.yaw
            repeat(150) {
                sim.drive(v, 1.0 / 120.0)
                v.hp = 100.0
            }
            return vAfter to abs(Math.toDegrees(v.yaw - y0))
        }
        val (centerSp, centerYaw) = impact(0.0)
        val (cornerSp, cornerYaw) = impact(-.7)
        assertTrue(centerSp > 400.0, "center T-bone imparts strong lateral velocity ($centerSp)")
        assertTrue(centerYaw < 1.0, "impulse through COM produces almost zero yaw ($centerYaw deg)")
        assertTrue(cornerSp > 150.0, "corner T-bone also shoves victim laterally ($cornerSp)")
        assertTrue(cornerYaw > 60.0, "corner T-bone produces large spin-out ($cornerYaw deg)")
        assertTrue(cornerYaw > centerYaw * 40.0)
    }


    @Test
    fun `MENU yaw damping keeps lab formula`() {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.MENU)
        val p = sim.cars[sim.sel]
        p.yaw = 0.0; p.vx = 0.0; p.vz = 0.0; p.turn = 2.0; p.hop = 0.0
        sim.drive(p, 1.0 / 120.0)
        val grip = p.setup.grip
        val rear = 0.0
        val expected = 2.0 * kotlin.math.exp(-(2.2 + grip * .48 - rear * 1.1) / 120.0)
        assertEquals(expected, p.turn, 1e-9)
    }
}
