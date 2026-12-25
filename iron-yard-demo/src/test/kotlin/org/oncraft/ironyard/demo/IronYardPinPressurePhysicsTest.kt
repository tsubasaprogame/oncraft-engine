package org.oncraft.ironyard.demo

import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Sustained pin/squeeze pressure physics below normal impact velocity threshold. */
class IronYardPinPressurePhysicsTest {
    private fun pinScenario(victimArmored: Boolean, activeThrottle: Boolean): Double {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.PLAYING)
        sim.ready = 0.0
        val a = sim.cars[sim.sel]; val b = sim.cars[0]
        for (q in sim.cars) q.active = q === a || q === b
        if (victimArmored) sim.fit(b, 2, 9) else {
            sim.fit(b, 2, 0)
            (b.parts["mod_tail"] ?: b.parts["tail"])?.let { it.free = true }
        }
        a.x = 0.0; a.z = 800.0; a.yaw = 0.0; a.vx = 0.0; a.vz = 500.0; a.hp = 100.0
        b.x = 0.0; b.z = 1025.0; b.yaw = 0.0; b.vx = 0.0; b.vz = 0.0; b.hp = 100.0
        if (activeThrottle) sim.keyDown("KeyW", false) else {
            // Coasting cars without throttle demand: freeze AI decisions by overriding lastAc each tick below.
        }
        var hpAfterInitial: Double? = null
        var maxHullR = 0.0
        for (i in 1..480) {
            if (!activeThrottle) { a.lastAc = 0.0; b.lastAc = 0.0 }
            sim.solve(1.0 / 120.0)
            if (!activeThrottle) { a.lastAc = 0.0; b.lastAc = 0.0 }
            for (c in listOf(a, b)) for (pt in c.hull) {
                maxHullR = maxOf(maxHullR, hypot(c.x + pt[0], c.z + pt[1]))
            }
            if (i == 60) hpAfterInitial = b.hp
        }
        assertTrue(maxHullR <= 1148.5, "pinned cars never pushed outside arena ring ($maxHullR)")
        return if (activeThrottle) (hpAfterInitial!! - b.hp) else (100.0 - b.hp)
    }

    @Test
    fun `sustained full-throttle pin deals progressive moderate damage instead of zero or instant melt`() {
        val pinLoss = pinScenario(victimArmored = false, activeThrottle = true)
        // After first 0.5s, remaining 3.5s of pin adds real crush damage, bounded to sane derby rate.
        assertTrue(pinLoss in 5.0..30.0, "3.5s sustained pin should add ~5-30 HP progressive crush loss, got $pinLoss")
    }

    @Test
    fun `coasting contact without engine push produces no sustained pin damage`() {
        val lossPassive = pinScenario(victimArmored = false, activeThrottle = false)
        assertTrue(lossPassive < 12.0, "without active throttle pin pressure stays zero after initial bump (loss=$lossPassive)")
    }

    @Test
    fun `direct contact calls with default penetration zero do not apply pin block`() {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.PLAYING)
        val c = sim.cars[0]; val q = sim.cars[1]
        c.x = 0.0; c.z = 0.0; c.yaw = 0.0; c.vx = 10.0; c.vz = 0.0; c.hp = 100.0; c.lastAc = 1.0
        q.x = 180.0; q.z = 0.0; q.yaw = Math.PI; q.vx = -10.0; q.vz = 0.0; q.hp = 100.0; q.lastAc = -1.0
        sim.time = 5.0
        // speed below 73 so normal hit skipped; default penetration=0 must also skip pin pressure.
        sim.contact(c, q, 1.0, 0.0, c.x + c.w, 0.0)
        assertEquals(100.0, c.hp, 1e-9)
        assertEquals(100.0, q.hp, 1e-9)
    }
}
