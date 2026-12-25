package org.oncraft.ironyard.demo

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Driven rear axle traction from rear tire condition: flat tires spin, uneven tires tug. */
class IronYardRearTractionPhysicsTest {

    private class Run(val t25: Double, val endSpeed: Double, val skidTicks: Int, val yawDeg: Double, val zTravel: Double)

    private fun run(
        tires: Map<String, Double>,
        state: IronYardSimulation.State = IronYardSimulation.State.PLAYING,
        boost: Boolean = false,
        seconds: Double = 2.0,
        stopAt25: Boolean = true,
    ): Run {
        val sim = IronYardSimulation(19L)
        sim.reset(false, false)
        sim.setState(state)
        sim.ready = 0.0
        sim.dry = true
        val c = sim.cars[sim.sel]
        for (q in sim.cars) q.active = q === c
        c.x = 0.0; c.z = 0.0; c.yaw = 0.0; c.vx = 0.0; c.vz = 0.0; c.hp = 100.0
        for ((k, v) in tires) c.tires[k] = v
        sim.keyDown("KeyW", false)
        if (boost) { c.nos = 100.0; sim.keyDown("ShiftLeft", false) }
        var t25 = -1.0
        var skidTicks = 0
        val y0 = c.yaw
        val ticks = (seconds * 120).toInt()
        for (i in 1..ticks) {
            sim.drive(c, 1.0 / 120.0)
            if (c.skid) skidTicks++
            val kmh = hypot(c.vx, c.vz) * .072
            if (t25 < 0.0 && kmh >= 25.0) {
                t25 = i / 120.0
                if (stopAt25) break
            }
        }
        sim.keyUp("KeyW"); sim.keyUp("ShiftLeft")
        return Run(t25, hypot(c.vx, c.vz), skidTicks, Math.toDegrees(c.yaw - y0), c.z)
    }

    @Test
    fun `healthy rear tires keep exact baseline launch and zero dry skid`() {
        val healthy = run(emptyMap(), seconds = 2.0)
        val explicitFull = run(mapOf("BL" to 1.0, "BR" to 1.0, "FL" to 1.0, "FR" to 1.0), seconds = 2.0)
        assertEquals(healthy.t25, explicitFull.t25, 0.0, "explicit 1.0 tires equal default")
        assertEquals(.408, healthy.t25, .015, "healthy dry 0-25 km/h launch stays at baseline")
        assertEquals(0, healthy.skidTicks, "healthy dry launch does not spin wheels")
    }

    @Test
    fun `deflated rear tires lose more launch traction than equally deflated front tires`() {
        val rearFlats = mapOf("BL" to .12, "BR" to .12)
        val frontFlats = mapOf("FL" to .12, "FR" to .12)
        val rear = run(rearFlats)
        val front = run(frontFlats)
        assertTrue(rear.t25 > front.t25 + .2, "flat driven rear tires hurt launch much more than front flats: rear=${rear.t25} front=${front.t25}")
        assertTrue(rear.skidTicks > 30, "destroyed rear tires spin and lay dry burnout skid ($rear.skidTicks ticks)")
        assertEquals(0, front.skidTicks, "front flats alone do not spin driven rear tires into burnout flag")
    }

    @Test
    fun `nitro traction efficiency drops on worn rear tires relative to healthy ones`() {
        val worn = mapOf("BL" to .5, "BR" to .5)
        val dryHealthy = run(emptyMap(), boost = false, seconds = .4, stopAt25 = false)
        val nosHealthy = run(emptyMap(), boost = true, seconds = .4, stopAt25 = false)
        val dryWorn = run(worn, boost = false, seconds = .4, stopAt25 = false)
        val nosWorn = run(worn, boost = true, seconds = .4, stopAt25 = false)
        // Relative speed multiplication from nitro over a fixed window: on healthy tires no
        // wheelspin penalty, on half-flat tires nitro torque spins wheels more (1.3x wear load).
        val ratioHealthy = nosHealthy.endSpeed / dryHealthy.endSpeed
        val ratioWorn = nosWorn.endSpeed / dryWorn.endSpeed
        assertTrue(nosWorn.endSpeed > dryWorn.endSpeed + 20.0, "nitro still accelerates worn-tire car (${nosWorn.endSpeed} vs ${dryWorn.endSpeed})")
        assertTrue(ratioHealthy > ratioWorn + .06, "nitro wheelspin penalty reduces relative boost gain on worn rear tires ($ratioHealthy vs $ratioWorn)")
    }

    @Test
    fun `asymmetric rear tire wear tugs car under throttle far more than when coasting`() {
        val asym = mapOf("BL" to .22, "BR" to .95)
        val driven = run(asym, stopAt25 = false, seconds = 2.0)
        val sym = run(mapOf("BL" to .22, "BR" to .22), stopAt25 = false, seconds = 2.0)
        assertTrue(abs(driven.yawDeg) > abs(sym.yawDeg) + 2.0, "unequal rear traction yaws chassis under power (asym=${driven.yawDeg} sym=${sym.yawDeg})")

        // Coast from same speed with no throttle: traction pull must disappear (only tiny passive tire pull remains).
        fun coastYaw(): Double {
            val sim = IronYardSimulation(19L)
            sim.reset(false, false)
            sim.setState(IronYardSimulation.State.PLAYING)
            sim.ready = 0.0; sim.dry = true
            val c = sim.cars[sim.sel]
            for (q in sim.cars) q.active = q === c
            c.x = 0.0; c.z = 0.0; c.yaw = 0.0; c.vx = 0.0; c.vz = 450.0; c.hp = 100.0
            for ((k, v) in asym) c.tires[k] = v
            val y0 = c.yaw
            repeat(120) { sim.drive(c, 1.0 / 120.0); c.x = 0.0; c.z = 0.0 }
            return abs(Math.toDegrees(c.yaw - y0))
        }
        val coast = coastYaw()
        assertTrue(abs(driven.yawDeg) > coast + 1.5, "traction tug under W much stronger than coasting tug (drive=${driven.yawDeg} coast=$coast)")
        assertTrue(driven.zTravel > 300.0)
    }

    @Test
    fun `MENU crash lab never raises PLAYING burnout skid from flat rear tires`() {
        val sim = IronYardSimulation(19L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.MENU)
        sim.ready = 0.0; sim.dry = true
        val c = sim.cars[sim.sel]
        for (q in sim.cars) q.active = q === c
        c.tires["BL"] = .12; c.tires["BR"] = .12
        c.vz = 500.0
        sim.keys.add("KeyW")
        repeat(120) { sim.drive(c, 1.0 / 120.0) }
        assertTrue(!c.skid, "MENU drive never sets PLAYING skid flag even with flat rear tires and W held")
    }

    @Test
    fun `single punctured rear tire limits whole axle like LSD and spins under throttle`() {
        // Differential torque limit: one rear tire at 0.12 (other healthy 1.0) must hurt
        // launch and spin, even though the arithmetic mean pair pressure is still 0.56.
        val healthy = run(emptyMap(), seconds = 2.0)
        val oneFlat = run(mapOf("BL" to .12, "BR" to 1.0), seconds = 2.0)
        val bothFlat = run(mapOf("BL" to .12, "BR" to .12), seconds = 2.0)
        assertTrue(oneFlat.t25 > healthy.t25 + .08, "one punctured rear tire slows launch despite healthy opposite twin (one=$oneFlat.t25 healthy=${healthy.t25})")
        assertTrue(oneFlat.t25 < bothFlat.t25, "one good rear tire still beats two flat rear tires (${oneFlat.t25} vs ${bothFlat.t25})")
        assertTrue(oneFlat.skidTicks > 20, "punctured single rear tire spins and lays burnout skid (${oneFlat.skidTicks} ticks)")
    }
}
