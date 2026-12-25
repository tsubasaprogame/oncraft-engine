package org.oncraft.ironyard.demo

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Distributed oil-film grip per axle and per side: understeer, oversteer and lateral pull. */
class IronYardOilAxlePhysicsTest {
    private fun simWithCar(): Pair<IronYardSimulation, IronYardCar> {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.PLAYING)
        sim.ready = 0.0
        val c = sim.cars[sim.sel]
        for (q in sim.cars) q.active = q === c
        c.x = 0.0; c.z = 0.0; c.yaw = 0.0; c.vx = 0.0; c.vz = 600.0; c.hp = 100.0
        return sim to c
    }

    private fun turnOnPatch(mode: String): Triple<Double, Double, Double> {
        val (sim, c) = simWithCar()
        val fx = c.l * .28
        when (mode) {
            "front" -> sim.props.slicks += IronYardProps.Slick(50, 0.0, fx, sim.time - 10.0, 52.0)
            "rear" -> sim.props.slicks += IronYardProps.Slick(51, 0.0, -fx, sim.time - 10.0, 52.0)
        }
        sim.keyDown("KeyW", false); sim.keyDown("KeyA", false)
        val y0 = c.yaw
        repeat(120) {
            sim.drive(c, 1.0 / 120.0)
            // Hold hull over the oil strip to isolate sustained axle traction from leaving patch.
            c.x = 0.0; c.z = 0.0
        }
        sim.keyUp("KeyW"); sim.keyUp("KeyA")
        val fwd = c.vx * kotlin.math.sin(c.yaw) + c.vz * kotlin.math.cos(c.yaw)
        val lat = c.vx * kotlin.math.cos(c.yaw) - c.vz * kotlin.math.sin(c.yaw)
        val slip = abs(Math.toDegrees(kotlin.math.atan2(lat, abs(fwd) + 1e-6)))
        return Triple(Math.toDegrees(c.yaw - y0), slip, kotlin.math.hypot(c.vx, c.vz))
    }

    @Test
    fun `oil under front axle understeers while oil under rear axle oversteers tail out`() {
        val (dryYaw, _, _) = turnOnPatch("dry")
        val (frontYaw, frontSlip, _) = turnOnPatch("front")
        val (rearYaw, rearSlip, _) = turnOnPatch("rear")
        assertTrue(dryYaw > 80.0, "dry baseline turns strongly ($dryYaw deg)")
        assertTrue(frontYaw in 4.0..30.0, "front oil makes nose plow nearly straight ($frontYaw deg vs $dryYaw dry)")
        assertTrue(frontSlip < 10.0, "understeering car skids nose along path not into turn ($frontSlip slip)")
        assertTrue(rearYaw > dryYaw * 1.15, "rear oil loosens tail and increases rotation ($rearYaw vs $dryYaw)")
        assertTrue(rearSlip > 50.0, "rear oil produces large tail-out drift angle ($rearSlip deg)")
        assertTrue(rearYaw > frontYaw * 3.0)
    }

    @Test
    fun `oil on one side pulls car toward slick side symmetrically`() {
        fun pullRun(mode: String): Pair<Double, Double> {
            val (sim, c) = simWithCar()
            c.vz = 500.0
            val ox = c.w * .62
            if (mode == "L") sim.props.slicks += IronYardProps.Slick(52, ox, 0.0, sim.time - 10.0, 45.0)
            if (mode == "R") sim.props.slicks += IronYardProps.Slick(53, -ox, 0.0, sim.time - 10.0, 45.0)
            val y0 = c.yaw
            repeat(90) { sim.drive(c, 1.0 / 120.0) }
            return Math.toDegrees(c.yaw - y0) to c.x
        }
        val (yDry, xDry) = pullRun("dry")
        val (yL, xL) = pullRun("L")
        val (yR, xR) = pullRun("R")
        assertEquals(0.0, yDry, 1e-6); assertEquals(0.0, xDry, 1e-6)
        assertTrue(yL > 4.0 && xL > 10.0, "left-side oil pulls nose and path left toward oil (yaw=$yL, x=$xL)")
        assertTrue(yR < -4.0 && xR < -10.0, "right-side oil pulls nose and path right toward oil (yaw=$yR, x=$xR)")
        assertTrue(abs(yL + yR) < 0.5 && abs(xL + xR) < 2.0, "left/right oil pull is symmetric ($yL/$yR, $xL/$xR)")
    }

    @Test
    fun `smooth slick coverage is continuous and prevents yaw chatter at oil edge`() {
        val (sim, c) = simWithCar()
        sim.props.slicks += IronYardProps.Slick(70, 0.0, 0.0, sim.time - 10.0, 60.0)
        assertEquals(1.0, sim.props.slickSmoothAt(0.0, 0.0), 1e-9, "slick core is full coverage")
        assertEquals(0.0, sim.props.slickSmoothAt(60.0, 0.0), 1e-9, "outside slick radius is zero coverage")
        val mid = sim.props.slickSmoothAt(0.8 * 60.0, 0.0)
        assertTrue(mid in .05..0.95, "transition band is smooth fractional film ($mid)")
        assertEquals(0.0, sim.props.slickSmoothAt(0.8 * 60.0, 0.0) - mid, 1e-12)

        // Car parked right at boundary sampling radius: yaw integration must not bang-bang.
        c.vz = 450.0; c.vx = 0.0
        var prevDy = 0.0
        var signFlips = 0
        repeat(180) {
            val y0 = c.yaw
            sim.drive(c, 1.0 / 120.0)
            c.x = 0.0; c.z = 0.0 // hold at edge of slick
            val dy = c.yaw - y0
            if (abs(dy) > 1e-4 && prevDy != 0.0 && (dy > 0) != (prevDy > 0)) signFlips++
            if (abs(dy) > 1e-4) prevDy = dy
        }
        assertTrue(signFlips <= 3, "oil edge does not cause bang-bang yaw chatter (signFlips=$signFlips over 1.5s)")
    }
}
