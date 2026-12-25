package org.oncraft.ironyard.demo

import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Global shock spacing against multi-zone alpha-bursts and healthy derby round resolution pace. */
class IronYardBattlePaceAndShockTest {
    private fun targetCar(state: IronYardSimulation.State): Pair<IronYardSimulation, IronYardCar> {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(state)
        sim.ready = 0.0
        val c = sim.cars[sim.sel]
        for (q in sim.cars) q.active = q === c
        sim.props.live.clear(); sim.props.bits.clear(); sim.props.blasts.clear()
        c.x = 0.0; c.z = 0.0; c.yaw = 0.0; c.vx = 0.0; c.vz = 0.0; c.hp = 100.0; c.hop = 0.0; c.up = 0.0
        sim.time = 10.0
        return sim to c
    }

    @Test
    fun `PLAYING shock interval spaces out simultaneous hits on different body zones`() {
        val (sim, c) = targetCar(IronYardSimulation.State.PLAYING)
        sim.hit(c, -1.0, 0.0, c.x + c.w, 0.0, 500.0, 10.0, 500.0)
        val afterFirst = c.hp
        assertTrue(afterFirst < 100.0)

        // Three distinct zones struck within 0.04s: global 120ms shock gate absorbs into one event.
        sim.time = 10.01
        sim.hit(c, 0.0, 1.0, 0.0, c.z + c.l * .85, 500.0, 10.0, 500.0)
        sim.time = 10.03
        sim.hit(c, 0.0, -1.0, 0.0, c.z - c.l * .85, 500.0, 10.0, 500.0)
        assertEquals(afterFirst, c.hp, 1e-9, "hits on fresh zones inside 75ms shock window are deferred, not stacked")

        // After 0.13s from first shock, a fresh-zone hit lands normally (not blocked by 0.24s zone cooldown).
        sim.time = 10.13
        sim.hit(c, 0.0, 1.0, 0.0, c.z + c.l * .85, 500.0, 10.0, 500.0)
        assertTrue(c.hp < afterFirst - 3.0, "follow-up impact after 120ms shock window deals damage")
    }

    @Test
    fun `MENU crash lab allows simultaneous multi-zone calibration hits`() {
        val (sim, c) = targetCar(IronYardSimulation.State.MENU)
        sim.hit(c, -1.0, 0.0, c.x + c.w, 0.0, 500.0, 10.0, 500.0)
        val afterFirst = c.hp
        sim.time = 10.01
        sim.hit(c, 0.0, 1.0, 0.0, c.z + c.l * .85, 500.0, 10.0, 500.0)
        assertTrue(c.hp < afterFirst - 5.0, "MENU keeps pure per-zone cooldown without global shock gate")
    }

    @Test
    fun `explosion damage ignores global shock gate after bumper impact`() {
        val (sim, c) = targetCar(IronYardSimulation.State.PLAYING)
        sim.hit(c, -1.0, 0.0, c.x + c.w, 0.0, 500.0, 10.0, 500.0)
        val afterBumper = c.hp
        sim.time = 10.02 // only 20ms after bumper shock (< 75ms global gate)
        sim.props.explode(c.x - 60.0, 0.0, null)
        assertTrue(afterBumper - c.hp > 15.0, "explosion is not swallowed by bumper shock spacing, loss=${afterBumper - c.hp}")
    }

    @Test
    fun `passive-field derby rounds terminate in OVER with substantial knockouts instead of mass timeouts`() {
        // Across 8 seeds with an idle player (field fights itself), verify every round resolves
        // via the real advance() finish conditions and that battles produce decisive attrition.
        var totalWrecks = 0
        for (seed in 1..8) {
            val sim = IronYardSimulation(seed * 1009L)
            sim.reset(false, false)
            sim.handleAction("go", null)
            sim.ready = 0.0
            var guard = 0
            while (sim.state == IronYardSimulation.State.PLAYING && guard < 130 * 60) {
                sim.advance(1.0 / 60.0)
                guard++
            }
            assertEquals(IronYardSimulation.State.OVER, sim.state, "round $seed must reach OVER state")
            assertTrue(guard < 125 * 60, "round $seed must not hang past round time limit")
            val alive = sim.cars.count { it.hp > 0 }
            val wrecks = sim.cars.size - alive
            assertTrue(wrecks >= 1, "round $seed must produce real knockouts rather than stalemate (got $wrecks wrecks)")
            totalWrecks += wrecks
            for (c in sim.cars) {
                assertTrue(c.hp.isFinite() && c.x.isFinite() && c.z.isFinite())
            }
        }
        assertTrue(totalWrecks >= 36, "8 self-fighting rounds must produce strong wrecks (got total $totalWrecks)")
    }
}
