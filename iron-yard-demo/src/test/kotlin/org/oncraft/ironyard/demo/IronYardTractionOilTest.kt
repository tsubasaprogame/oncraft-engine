package org.oncraft.ironyard.demo

import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Longitudinal tire traction limit on oil: wheelspin-limited launches without touching dry accel. */
class IronYardTractionOilTest {
    private class Launch(val t25: Double, val skidTicks: Int)

    private fun launch(mode: String, state: IronYardSimulation.State = IronYardSimulation.State.PLAYING): Launch {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(state)
        sim.ready = 0.0
        val c = sim.cars[sim.sel]
        for (q in sim.cars) q.active = q === c
        c.x = 0.0; c.z = 0.0; c.yaw = 0.0; c.vx = 0.0; c.vz = 0.0; c.hp = 100.0
        val fx = c.l * .28
        when (mode) {
            "full" -> sim.props.slicks += IronYardProps.Slick(80, 0.0, 0.0, sim.time - 10.0, 160.0)
            "rear" -> sim.props.slicks += IronYardProps.Slick(81, 0.0, -fx, sim.time - 10.0, 55.0)
            "front" -> sim.props.slicks += IronYardProps.Slick(82, 0.0, fx, sim.time - 10.0, 55.0)
        }
        sim.keyDown("KeyW", false)
        var t25 = -1.0
        var skidTicks = 0
        for (i in 1..600) {
            sim.drive(c, 1.0 / 120.0)
            c.x = 0.0; c.z = 0.0
            if (c.skid) skidTicks++
            if (t25 < 0.0 && hypot(c.vx, c.vz) * .072 >= 25.0) { t25 = i / 120.0; break }
        }
        sim.keyUp("KeyW")
        return Launch(t25, skidTicks)
    }

    @Test
    fun `dry launch acceleration and skid flags are completely unchanged`() {
        val dry = launch("dry")
        assertEquals(.408, dry.t25, .015, "dry 0-25 km/h time stays exact baseline (~0.408s)")
        assertEquals(0, dry.skidTicks, "dry straight launch does not trigger false wheelspin skid")
    }

    @Test
    fun `rear drive oil weakens launch more than front axle oil`() {
        val dry = launch("dry").t25
        val front = launch("front")
        val rear = launch("rear")
        assertTrue(front.t25 > dry + .03 && front.t25 < rear.t25,
            "front oil slightly reduces launch but rear oil weakens driven axle much more (dry=$dry front=${front.t25} rear=${rear.t25})")
        assertTrue(rear.skidTicks > 20, "rear oil launch spins tires and writes skid ($rear.skidTicks ticks)")
        assertEquals(0, front.skidTicks, "front-only oil with rear drive wheels gripping does not lay full skid")
    }

    @Test
    fun `full oil launch spins wheels heavily and recovers normal drive after leaving oil`() {
        val dryT = launch("dry").t25
        val full = launch("full")
        assertTrue(full.t25 > dryT * 1.8, "full oil 0-25 launch at least 1.8x slower than dry (${full.t25} vs $dryT)")
        assertTrue(full.skidTicks > 60, "full oil launch continuously flags wheelspin skid")

        // Once oil slicks are gone, car accelerates to normal top speed (no lasting damage).
        val sim = IronYardSimulation(7L)
        sim.reset(false, false); sim.setState(IronYardSimulation.State.PLAYING); sim.ready = 0.0
        val c = sim.cars[sim.sel]
        for (q in sim.cars) q.active = q === c
        c.x = 0.0; c.z = 0.0; c.vx = 0.0; c.vz = 0.0; c.yaw = 0.0
        sim.props.slicks += IronYardProps.Slick(90, 0.0, 0.0, sim.time - 10.0, 160.0)
        sim.keyDown("KeyW", false)
        repeat(120) { sim.drive(c, 1.0 / 120.0); c.x = 0.0; c.z = 0.0 }
        val onOilVz = c.vz
        sim.props.slicks.clear()
        repeat(360) { sim.drive(c, 1.0 / 120.0); c.x = 0.0; c.z = 0.0 }
        assertTrue(c.vz > onOilVz + 250.0 && c.vz > 750.0, "leaving oil restores normal acceleration and top speed ($onOilVz -> ${c.vz})")
    }

    @Test
    fun `MENU straight launch ignores oil traction limit`() {
        val dry = launch("dry", IronYardSimulation.State.MENU).t25
        // In MENU tractionOilFactor is disabled: test velocity directly over fixed ticks instead.
        fun vzAtTicks(withOil: Boolean): Double {
            val sim = IronYardSimulation(7L)
            sim.reset(false, false); sim.setState(IronYardSimulation.State.MENU)
            val c = sim.cars[sim.sel]
            c.x = 0.0; c.z = 0.0; c.vz = 0.0; c.yaw = 0.0
            if (withOil) sim.props.slicks += IronYardProps.Slick(95, 0.0, 0.0, sim.time - 10.0, 160.0)
            sim.keyDown("KeyW", false)
            repeat(60) { sim.drive(c, 1.0 / 120.0) }
            return c.vz
        }
        assertEquals(vzAtTicks(false), vzAtTicks(true), 1e-9, "MENU engine acceleration on oil equals dry")
    }
}
