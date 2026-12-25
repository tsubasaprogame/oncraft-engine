package org.oncraft.ironyard.demo

import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertTrue

/** Intake/blower detachment impact on engine drive, nitro power and nitro heat load. */
class IronYardBlowerNitroPhysicsTest {
    private class Stats(val topW: Double, val topBoost: Double, val maxHeat: Double)

    private fun measure(tearBlower: Boolean, hoodCat: Int = -1): Stats {
        val s = IronYardSimulation(7L)
        s.reset(false, false)
        s.setState(IronYardSimulation.State.PLAYING)
        s.ready = 0.0
        val p = s.cars[s.sel]
        for (q in s.cars) q.active = q === p
        if (hoodCat >= 0) s.fit(p, 6, hoodCat)
        val b = p.parts["mod_boost"] ?: p.parts["boost"]
        if (tearBlower && b != null) b.free = true
        p.x = 0.0; p.z = 0.0; p.yaw = 0.0; p.vx = 0.0; p.vz = 0.0; p.hp = 100.0
        s.keyDown("KeyW", false)
        var topW = 0.0
        repeat(900) {
            s.drive(p, 1.0 / 120.0); p.x = 0.0; p.z = 0.0
            topW = maxOf(topW, hypot(p.vx, p.vz) * .072)
        }
        p.nos = 100.0; p.rearm = 0.0
        s.keyDown("ShiftLeft", false)
        var topB = 0.0; var maxHeat = p.heat
        repeat(240) {
            s.drive(p, 1.0 / 120.0); p.x = 0.0; p.z = 0.0
            topB = maxOf(topB, hypot(p.vx, p.vz) * .072)
            maxHeat = maxOf(maxHeat, p.heat)
        }
        s.keyUp("ShiftLeft")
        repeat(3) {
            p.nos = 100.0; p.rearm = 0.0
            s.keyDown("ShiftLeft", false)
            repeat(120) { s.drive(p, 1.0 / 120.0); p.x = 0.0; p.z = 0.0; maxHeat = maxOf(maxHeat, p.heat) }
            s.keyUp("ShiftLeft")
            repeat(120) { s.drive(p, 1.0 / 120.0); p.x = 0.0; p.z = 0.0 }
        }
        s.keyUp("KeyW")
        return Stats(topW, topB, maxHeat)
    }

    @Test
    fun `torn intake lowers stock engine top speed even at zero hood motor upgrade`() {
        val intact = measure(false, -1)
        val torn = measure(true, -1)
        assertTrue(intact.topW in 60.0..66.0, "stock W top baseline ~63 km/h (${intact.topW})")
        assertTrue(torn.topW < intact.topW - 1.5, "torn blower slows engine drive even at motor=0 (${torn.topW} vs ${intact.topW})")
    }

    @Test
    fun `torn blower cuts nitro boost speed gain and erases hood upgrade advantage`() {
        val intactStock = measure(false, -1)
        val tornStock = measure(true, -1)
        val intactStockGain = intactStock.topBoost - intactStock.topW
        val tornStockGain = tornStock.topBoost - tornStock.topW
        assertTrue(intactStockGain > 30.0, "intact nitro adds strong boost gain ($intactStockGain km/h)")
        assertTrue(tornStockGain < intactStockGain - 12.0, "torn intake cuts nitro gain strongly ($tornStockGain vs $intactStockGain)")

        val hoodUpIntact = measure(false, 5)
        val hoodUpTorn = measure(true, 5)
        assertTrue(hoodUpIntact.topBoost > hoodUpTorn.topBoost + 20.0,
            "losing blower erases hood nitro upgrade speed advantage (${hoodUpIntact.topBoost} vs ${hoodUpTorn.topBoost})")
    }

    @Test
    fun `nitro through torn intake runs hotter than sealed intake`() {
        val intact = measure(false, -1)
        val torn = measure(true, -1)
        assertTrue(torn.maxHeat > intact.maxHeat + .05, "leaky torn intake makes nitro burn hotter (${torn.maxHeat} vs ${intact.maxHeat})")
        assertTrue(intact.maxHeat < .85, "intact nitro bursts on stock cooling never overheat (${intact.maxHeat})")
    }
}
