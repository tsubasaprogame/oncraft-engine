package org.oncraft.ironyard.demo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Attribution of KO/score rewards for pin pressure kills and delayed fuel-tank fire deaths. */
class IronYardTacticAttributionPhysicsTest {
    @Test
    fun `pin knockout credits pusher kos and bonus once without farming dead wreck`() {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.PLAYING)
        sim.time = 10.0
        val a = sim.cars[sim.sel]; val b = sim.cars[0]
        a.x = -80.0; a.z = 0.0; a.yaw = Math.PI / 2; a.vx = 20.0; a.vz = 0.0; a.hp = 100.0; a.lastAc = 1.0
        b.x = 80.0; b.z = 0.0; b.yaw = Math.PI / 2; b.vx = 0.0; b.vz = 0.0; b.hp = 5.0 // almost dead from prior fight
        // Clean unarmored side or rear target so pin hit kills quickly:
        b.parts["doorL"]?.free = true; b.parts["doorR"]?.free = true
        val kos0 = a.kos
        val score0 = a.score
        // Push a into b with low normal speed (<73) and explicit penetration > .15:
        sim.contact(a, b, 1.0, 0.0, (a.x + b.x) * .5, 0.0, penetration = 0.5)
        // Also run short follow-up pin contacts in case first one rolled low shield:
        repeat(12) { k ->
            a.x = b.x - 120.0; a.vx = 15.0; b.vx = 0.0
            a.lastAc = 1.0; b.lastAc = 0.0
            sim.contact(a, b, 1.0, 0.0, b.x - b.w, b.z, penetration = 0.5)
            sim.time += .25
        }
        assertTrue(b.hp <= 0.0, "low HP pinned victim got finished by pressure: hp=${b.hp}")
        assertEquals(kos0 + 1, a.kos, "pin knockout increments attacker kos by exactly 1")
        assertTrue(a.score - score0 >= 350, "pin knockout grants at least +350 KO bonus (got ${a.score - score0})")
        assertEquals("ВЫБИВАНИЕ", sim.toast.substringBefore("  "), "KO toast shown for pin knockout")

        val scoreAfterKo = a.score
        val kosAfterKo = a.kos
        repeat(10) {
            sim.time += .5
            a.lastAc = 1.0
            sim.contact(a, b, 1.0, 0.0, b.x - b.w, b.z, penetration = 0.5)
        }
        assertEquals(kosAfterKo, a.kos, "hitting dead wreck never farms more KOs")
        assertEquals(scoreAfterKo, a.score, "hitting dead wreck never farms more score")
    }

    @Test
    fun `non-lethal pin score is rate-limited to half second cadence`() {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.PLAYING)
        sim.ready = 0.0
        val a = sim.cars[sim.sel]; val b = sim.cars[0]
        for (q in sim.cars) q.active = q === a || q === b
        // Bare rear tail so pin hits always pass armor gates cleanly.
        sim.fit(b, 2, 0)
        (b.parts["mod_tail"] ?: b.parts["tail"])?.let { it.free = true }
        a.x = 0.0; a.z = 800.0; a.yaw = 0.0; a.vx = 0.0; a.vz = 500.0; a.hp = 100.0
        b.x = 0.0; b.z = 1025.0; b.yaw = 0.0; b.vx = 0.0; b.vz = 0.0; b.hp = 100.0
        sim.keyDown("KeyW", false)
        var credits = 0
        var prevPinTime = a.pinScoreTime
        for (i in 1..420) { // 3.5 seconds of sustained pin
            sim.solve(1.0 / 120.0)
            if (a.pinScoreTime != prevPinTime) { credits++; prevPinTime = a.pinScoreTime }
        }
        assertTrue(b.hp < 100.0 && b.hp > 45.0, "pin scenario deals non-lethal damage in window (b.hp=${b.hp})")
        assertTrue(credits in 1..8, "at half-second cadence 3.5s window yields at most 8 pin credits, got $credits")
        assertEquals(0, a.kos, "non-lethal pin pressure never increments kos")
    }

    @Test
    fun `delayed fuel fire death credits last attacker inside 20s window`() {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.PLAYING)
        sim.ready = 0.0
        sim.time = 50.0
        val a = sim.cars[sim.sel]; val v = sim.cars[0]
        for (q in sim.cars) q.active = q === a || q === v
        // Real frontal/side contact from attacker A onto victim V sets lastAttackerIdx on V.
        a.x = -180.0; a.z = 0.0; a.yaw = Math.PI / 2; a.vx = 700.0; a.vz = 0.0; a.hp = 100.0
        v.x = 0.0; v.z = 0.0; v.yaw = 0.0; v.vx = 0.0; v.vz = 0.0; v.hp = 100.0
        sim.contact(a, v, 1.0, 0.0, v.x - v.w, 0.0)
        assertEquals(a.i, v.lastAttackerIdx, "contact impact records last attacker id on victim")
        assertEquals(50.0, v.lastAttackTime, 1e-9)

        // Victim's tank is now breached and it is down to 6 HP -> fuel fire finishes it over ~1.5s.
        v.tankIntegrity = .2; v.tankFuel = 1.0; v.hp = 6.0
        val kosBeforeBurn = a.kos
        val scoreBeforeBurn = a.score
        for (q in sim.cars) q.active = q === v // only burning victim steps drive
        var ticks = 0
        while (v.hp > 0.0 && ticks < 120 * 10) {
            sim.drive(v, 1.0 / 120.0)
            sim.time += 1.0 / 120.0
            ticks++
        }
        assertTrue(v.hp <= 0.0, "fire finished low-HP victim")
        assertTrue(ticks / 120.0 < 20.0, "death occurred well inside 20s attribution window")
        assertEquals(kosBeforeBurn + 1, a.kos, "delayed fire kill credits attacker kos exactly once")
        assertEquals(scoreBeforeBurn + 350, a.score, "delayed fire kill grants +350 KO score without double counting")

        // Further burning drive ticks never credit again.
        repeat(240) { sim.drive(v, 1.0 / 120.0); sim.time += 1.0 / 120.0 }
        assertEquals(kosBeforeBurn + 1, a.kos)
    }

    @Test
    fun `fuel fire death after 20s attribution window does not credit stale attacker`() {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.PLAYING)
        sim.ready = 0.0
        sim.time = 100.0
        val a = sim.cars[sim.sel]; val v = sim.cars[0]
        for (q in sim.cars) q.active = q === v
        v.x = 0.0; v.z = 0.0; v.yaw = 0.0; v.hp = 100.0
        v.lastAttackerIdx = a.i; v.lastAttackTime = 100.0 // hit 25 seconds ago (> 20s window)
        v.tankIntegrity = .2; v.hp = 6.0
        sim.time = 125.0
        val kosBefore = a.kos; val scoreBefore = a.score
        repeat(120 * 4) { sim.drive(v, 1.0 / 120.0); sim.time += 1.0 / 120.0 }
        assertTrue(v.hp <= 0.0, "burn killed victim")
        assertEquals(kosBefore, a.kos, "stale attribution older than 20s gives no delayed KO credit")
        assertEquals(scoreBefore, a.score, "stale attribution gives no delayed KO bonus")
    }
}
