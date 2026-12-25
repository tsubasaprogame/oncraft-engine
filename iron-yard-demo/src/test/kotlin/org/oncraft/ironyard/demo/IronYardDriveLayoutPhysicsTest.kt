package org.oncraft.ironyard.demo

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Drivetrain layout physics: RWD rear-bias, FWD hot-hatch front-drive, AWD 4x4 and rally four-wheel drive. */
class IronYardDriveLayoutPhysicsTest {

    private class Launch(val t25: Double, val skidTicks: Int, val endSpeed: Double, val yawDeg: Double)

    private fun launch(
        carIdx: Int,
        oilMode: String? = null,
        tires: Map<String, Double> = emptyMap(),
        seconds: Double = 1.8,
        stopAt25: Boolean = false,
    ): Launch {
        val sim = IronYardSimulation(71L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.PLAYING)
        sim.ready = 0.0
        sim.dry = true
        sim.sel = carIdx
        val c = sim.cars[carIdx]
        for (q in sim.cars) q.active = q === c
        c.x = 0.0; c.z = 0.0; c.yaw = 0.0; c.vx = 0.0; c.vz = 0.0; c.hp = 100.0
        for ((k, v) in tires) c.tires[k] = v
        val fx = c.l * .28
        when (oilMode) {
            "full" -> sim.props.slicks += IronYardProps.Slick(80, 0.0, 0.0, sim.time - 10.0, 160.0)
            "front" -> sim.props.slicks += IronYardProps.Slick(81, 0.0, fx, sim.time - 10.0, 55.0)
            "rear" -> sim.props.slicks += IronYardProps.Slick(82, 0.0, -fx, sim.time - 10.0, 55.0)
        }
        sim.keyDown("KeyW", false)
        var t25 = -1.0
        var skidTicks = 0
        val y0 = c.yaw
        val ticks = (seconds * 120).toInt()
        for (i in 1..ticks) {
            sim.drive(c, 1.0 / 120.0)
            c.x = 0.0; c.z = 0.0 // stay on slick patch
            if (c.skid) skidTicks++
            if (t25 < 0.0 && hypot(c.vx, c.vz) * .072 >= 25.0) {
                t25 = i / 120.0
                if (stopAt25) break
            }
        }
        return Launch(t25, skidTicks, hypot(c.vx, c.vz), Math.toDegrees(c.yaw - y0))
    }

    @Test
    fun `layout mapping assigns hot hatch fwd baja and rally awd and others rwd`() {
        assertEquals(IronYardData.DriveLayout.FWD, IronYardData.driveLayoutFor(4))
        assertEquals(IronYardData.DriveLayout.AWD, IronYardData.driveLayoutFor(6))
        assertEquals(IronYardData.DriveLayout.AWD, IronYardData.driveLayoutFor(8))
        for (i in listOf(0, 1, 2, 3, 5, 7)) assertEquals(IronYardData.DriveLayout.RWD, IronYardData.driveLayoutFor(i))
    }

    @Test
    fun `FWD hot hatch suffers in front oil while RWD suffers in rear oil`() {
        val fwdRear = launch(4, oilMode = "rear", stopAt25 = true)
        val fwdFront = launch(4, oilMode = "front", stopAt25 = true)
        val fwdFrontFullWindow = launch(4, oilMode = "front")
        val fwdRearFullWindow = launch(4, oilMode = "rear")
        assertTrue(fwdFront.t25 > fwdRear.t25 + .08, "FWD launches worse with oil under driven front wheels (front=${fwdFront.t25} rear=${fwdRear.t25})")
        assertTrue(fwdFrontFullWindow.skidTicks > 20, "FWD spins front tires on front oil (${fwdFrontFullWindow.skidTicks} ticks)")
        assertEquals(0, fwdRearFullWindow.skidTicks, "oil under non-driven rear wheels of FWD does not trigger driven skid flag")

        val rwdRear = launch(7, oilMode = "rear", stopAt25 = true)
        val rwdFront = launch(7, oilMode = "front", stopAt25 = true)
        assertTrue(rwdRear.t25 > rwdFront.t25 + .08, "RWD still launches worse on rear oil (${rwdRear.t25} vs ${rwdFront.t25})")
    }

    @Test
    fun `FWD flat front tires hurt launch more than flat rear tires opposite of RWD`() {
        val frontFlatF = launch(4, tires = mapOf("FL" to .12, "FR" to .12), stopAt25 = true)
        val rearFlatF = launch(4, tires = mapOf("BL" to .12, "BR" to .12), stopAt25 = true)
        assertTrue(frontFlatF.t25 > rearFlatF.t25 + .2, "FWD front flats cripple launch more than rear flats (${frontFlatF.t25} vs ${rearFlatF.t25})")

        val frontFlatR = launch(7, tires = mapOf("FL" to .12, "FR" to .12), stopAt25 = true)
        val rearFlatR = launch(7, tires = mapOf("BL" to .12, "BR" to .12), stopAt25 = true)
        assertTrue(rearFlatR.t25 > frontFlatR.t25 + .2, "RWD rear flats still cripple launch more than front flats (${rearFlatR.t25} vs ${frontFlatR.t25})")
    }

    @Test
    fun `AWD handles single axle oil symmetrically and resists single flat tire better than RWD`() {
        val awdDry = launch(6).t25
        val awdRearOil = launch(6, oilMode = "rear").t25
        val awdFrontOil = launch(6, oilMode = "front").t25
        val rFwdDry = launch(7).t25
        val rFwdRearOil = launch(7, oilMode = "rear").t25
        val awdRatio = awdRearOil / awdDry
        val rwdRatio = rFwdRearOil / rFwdDry
        assertTrue(abs(awdRearOil / awdDry - awdFrontOil / awdDry) < .08, "AWD symmetric oil load gives similar launch time on front vs rear oil (${awdFrontOil} vs ${awdRearOil}, dry=$awdDry)")
        assertTrue(awdRatio < rwdRatio - .15, "AWD loses proportionally less launch on rear oil than RWD ($awdRatio vs $rwdRatio)")

        val awdOneFlat = launch(6, tires = mapOf("BL" to .12, "BR" to 1.0)).t25
        val rwdOneFlat = launch(0, tires = mapOf("BL" to .12, "BR" to 1.0)).t25
        val rwd0Dry = launch(0).t25
        val relAwd = awdOneFlat / awdDry
        val relRwd = rwdOneFlat / rwd0Dry
        assertTrue(relAwd < relRwd - .08, "one flat rear tire hurts relative launch less on 4x4 than on RWD ($relAwd vs $relRwd)")
    }

    @Test
    fun `throttle tug comes from driven axle for FWD and RWD respectively`() {
        val fFrontAsym = launch(4, tires = mapOf("FL" to .25, "FR" to .95), seconds = 1.5).yawDeg
        val fRearAsym = launch(4, tires = mapOf("BL" to .25, "BR" to .95), seconds = 1.5).yawDeg
        assertTrue(abs(fFrontAsym) > abs(fRearAsym) + 1.0, "FWD tug comes from front tire asymmetry (front=$fFrontAsym rear=$fRearAsym)")

        val rRearAsym = launch(7, tires = mapOf("BL" to .25, "BR" to .95), seconds = 1.5).yawDeg
        val rFrontAsym = launch(7, tires = mapOf("FL" to .25, "FR" to .95), seconds = 1.5).yawDeg
        assertTrue(abs(rRearAsym) > abs(rFrontAsym) + 1.0, "RWD tug comes from rear tire asymmetry (rear=$rRearAsym front=$rFrontAsym)")
    }
}
