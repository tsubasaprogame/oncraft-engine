package org.oncraft.ironyard.demo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Rear fuel-tank vulnerability, armor protection and finite leak-fire physics. */
class IronYardFuelTankPhysicsTest {
    private fun rearHitsToBreach(cfgB: Int, tailFree: Boolean, speed: Double): Int {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.PLAYING)
        val c = sim.cars[0]
        sim.fit(c, 2, cfgB)
        if (tailFree) (c.parts["mod_tail"] ?: c.parts["tail"])?.let { it.free = true }
        for (h in 1..25) {
            c.x = 0.0; c.z = 0.0; c.yaw = 0.0
            sim.hit(c, 0.0, -1.0, 0.0, -c.l * .85, speed, 0.0, speed)
            sim.time += .5
            c.hp = 100.0 // isolate tank wear from HP loss
            if (c.tankIntegrity < .35) return h
        }
        return -1
    }

    @Test
    fun `rear armor level and intact bumper protect fuel tank from rear rams`() {
        val maxArmor = rearHitsToBreach(9, false, 700.0)
        val stock = rearHitsToBreach(-1, false, 700.0)
        val bare = rearHitsToBreach(0, true, 700.0)
        assertTrue(stock in 2..5, "stock tail protects tank for a few medium rear rams, got $stock")
        assertTrue(maxArmor >= stock + 1, "heavy level-9 tail protects tank longer ($maxArmor vs $stock)")
        assertTrue(bare < stock, "torn-off tail bumper exposes tank to faster puncture ($bare vs $stock)")
    }

    @Test
    fun `front and pure side hits do not wear fuel tank`() {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.PLAYING)
        val c = sim.cars[0]
        c.x = 0.0; c.z = 0.0; c.yaw = 0.0
        for (i in 0..4) {
            sim.hit(c, 0.0, 1.0, 0.0, c.l * .85, 900.0, 0.0, 900.0)
            sim.time += .5
            sim.hit(c, -1.0, 0.0, c.x + c.w, 0.0, 900.0, 0.0, 900.0)
            sim.time += .5
        }
        assertEquals(1.0, c.tankIntegrity, 1e-9, "front and pure door side hits never damage rear fuel tank")
        assertEquals(1.0, c.tankFuel, 1e-9)
    }

    @Test
    fun `breached tank leak fire burns finite fuel self-extinguishes and does not kill unhit healthy car`() {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.PLAYING)
        sim.ready = 0.0
        val p = sim.cars[sim.sel]
        for (q in sim.cars) q.active = q === p
        p.tankIntegrity = .2
        p.x = 0.0; p.z = 0.0; p.yaw = 0.0
        var fireOutTime = -1.0
        for (i in 1..60 * 25) {
            sim.advance(1.0 / 60.0)
            if (fireOutTime < 0.0 && p.tankFuel <= 0.0) { fireOutTime = i / 60.0; break }
        }
        assertTrue(fireOutTime > 12.0 && fireOutTime < 18.0, "leak fire burns out in ~15s, got $fireOutTime")
        assertTrue(p.hp in 35.0..42.0, "full-tank leak fire burns ~61 HP total leaving unhit car alive, hp=${p.hp}")
        assertEquals(0.0, p.tankFuel, 0.0)
        // Fire stays out: more driving does not cause further burn damage.
        val hpAfterOut = p.hp
        repeat(600) { sim.drive(p, 1.0 / 120.0); p.x = 0.0; p.z = 0.0 }
        assertEquals(hpAfterOut, p.hp, 1e-9, "extinguished tank leak never reignites")
    }

    @Test
    fun `fuel leak only runs in PLAYING and shows flame particles plus HUD warning`() {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.PLAYING)
        sim.ready = 0.0
        val p = sim.cars[sim.sel]
        for (q in sim.cars) q.active = q === p
        p.tankIntegrity = .2
        sim.drive(p, 1.0 / 120.0)
        assertTrue(p.tankFuel < 1.0, "leaking fuel drains tankFuel in PLAYING")
        assertTrue(p.spark != null, "burning fuel emits rear flame/spark particles via existing channel")

        val snap = IronYardPresentation(1280, 720).snapshot(sim, 1.0 / 60.0, 1, 1)
        val hud = snap.ironYardHud!!
        assertTrue(hud.damage.contains("ПОЖАР В БАКЕ"), "HUD warns player about active tank fire: ${hud.damage}")
        // Flame particles actually stream into native client dynamic mesh list under existing Sparks mesh id.
        val flameMeshId = 3_000_000 + p.i * 10 + 1
        assertTrue(snap.ironYardScene!!.meshes.any { it.id == flameMeshId },
            "burning tank emits flame particle mesh into snapshot dynamic scene")

        // MENU never leaks or burns fuel.
        sim.setState(IronYardSimulation.State.MENU)
        val fuelAtMenu = p.tankFuel
        repeat(240) { sim.drive(p, 1.0 / 120.0) }
        assertEquals(fuelAtMenu, p.tankFuel, 1e-12, "MENU never drains tank fuel")
    }

    @Test
    fun `breach moment reports dedicated lastHit message`() {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.PLAYING)
        val c = sim.cars[0]
        sim.fit(c, 2, 0)
        (c.parts["mod_tail"] ?: c.parts["tail"])?.let { it.free = true }
        var guard = 0
        while (c.tankIntegrity >= .35 && guard++ < 15) {
            c.x = 0.0; c.z = 0.0; c.yaw = 0.0
            sim.hit(c, 0.0, -1.0, 0.0, -c.l * .85, 900.0, 0.0, 900.0)
            sim.time += .5
            c.hp = 100.0
        }
        assertTrue(c.tankIntegrity < .35, "tank breached by bare rear slams")
        assertEquals("Пробит топливный бак!", c.lastHit)
    }
}
