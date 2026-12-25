package org.oncraft.ironyard.demo

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Post-mortem structural battering of dead PLAYING wrecks: crush, hull outline, ejections. */
class IronYardWreckCrushPhysicsTest {

    private fun rig(state: IronYardSimulation.State = IronYardSimulation.State.PLAYING): Pair<IronYardSimulation, IronYardCar> {
        val sim = IronYardSimulation(61L)
        sim.reset(false, false)
        sim.setState(state)
        sim.ready = 0.0
        sim.dry = true
        val w = sim.cars[sim.sel]
        for (q in sim.cars) q.active = q === w
        w.x = 0.0; w.z = 0.0; w.yaw = 0.0; w.vx = 0.0; w.vz = 0.0; w.hp = 0.0; w.turn = 0.0
        return sim to w
    }

    private fun frontSlam(sim: IronYardSimulation, w: IronYardCar, advanceClock: Double = .5) {
        sim.time += advanceClock
        sim.hit(w, nx = 0.0, nz = -1.0, px = w.x, pz = w.z + w.l * .92, speed = 680.0, slide = 0.0, closing = 680.0)
    }

    @Test
    fun `repeated heavy slams deform dead wreck and shed parts without changing HP or KO score`() {
        val (sim, w) = rig()
        val score0 = w.score
        val mass0 = w.m
        repeat(10) { frontSlam(sim, w) }
        assertEquals(0.0, w.hp, 0.0, "dead wreck HP stays exactly zero after battering")
        assertEquals(score0, w.score, "wreck score does not change from being battered")
        assertTrue((w.crush["F"] ?: 0.0) > 8.0, "front crush accumulates on dead wreck (${w.crush["F"]})")
        assertTrue(w.parts.values.any { it.mesh?.dented == true }, "body meshes are dented on dead wreck")
        val ramFree = w.parts["ram"]?.free == true || w.parts["mod_ram"]?.free == true
        val hoodFree = w.parts["hood"]?.free == true || w.parts["mod_hood"]?.free == true
        assertTrue(ramFree || hoodFree, "hard battering tears front bumper or hood off wreck")
        assertTrue(w.m < mass0 - .005, "detached parts also shed live mass of wreck (${w.m} < $mass0)")

        // Mesh vertex displacement stays hard-bounded and finite even after 40 more slams.
        repeat(40) { frontSlam(sim, w) }
        for (p in w.parts.values) {
            val m = p.mesh ?: continue
            for (j in m.v.indices) {
                assertTrue(m.v[j].isFinite(), "vertex finite")
                if (j % 3 == 1) assertTrue(abs(m.v[j] - m.base[j]) <= 16.001, "Y vertex cap respected")
                else assertTrue(abs(m.v[j] - m.base[j]) <= 34.001, "X/Z vertex cap respected")
            }
        }
        assertEquals(0.0, w.hp, 0.0)
    }

    @Test
    fun `gentle pushing or low closing force never deforms dead wreck`() {
        val (sim, w) = rig()
        repeat(8) {
            sim.time += .6
            sim.hit(w, nx = 0.0, nz = -1.0, px = w.x, pz = w.z + w.l * .9, speed = 110.0, slide = 0.0, closing = 110.0)
        }
        assertTrue(w.crush.values.all { it == 0.0 }, "low-speed pushing below 150 u/s does not dent wreck")
        assertTrue(w.damage.values.all { it == 0.0 }, "low-speed pushing adds zero structural damage")
        assertTrue(w.parts.values.none { it.free }, "no parts ejected from gentle pushing")
    }

    @Test
    fun `front battering physically shortens collision outline and side battering narrows flank`() {
        val (sim, w) = rig()
        val maxZBefore = sim.outline(w).maxOf { it[1] }
        repeat(12) { frontSlam(sim, w) }
        w.hull = sim.outline(w)
        val maxZAfter = sim.outline(w).maxOf { it[1] }
        assertTrue(maxZAfter < maxZBefore - 5.0, "crushed nose physically shortens SAT outline (${maxZBefore} -> ${maxZAfter})")

        // Fresh wreck, batter right side (x negative local? side from x >= 0 -> L at +x): test +x side.
        val (simS, ws) = rig()
        val maxXBefore = simS.outline(ws).maxOf { it[0] }
        repeat(6) {
            simS.time += .6
            simS.hit(ws, nx = -1.0, nz = 0.0, px = ws.x + ws.w * .95, pz = ws.z, speed = 640.0, slide = 0.0, closing = 640.0)
        }
        val maxXAfter = simS.outline(ws).maxOf { it[0] }
        assertTrue(maxXAfter < maxXBefore - 1.0, "side structural battering recesses flank outline (${maxXBefore} -> ${maxXAfter})")
    }

    @Test
    fun `contact ramming dead wreck pushes it with zero HP change and zero award points`() {
        val (sim, wreck) = rig()
        val rammer = sim.cars.first { it !== wreck }
        rammer.active = true
        rammer.hp = 100.0
        rammer.x = 0.0; rammer.z = -200.0; rammer.yaw = 0.0; rammer.vx = 0.0; rammer.vz = 720.0
        wreck.x = 0.0; wreck.z = 0.0; wreck.yaw = 0.0; wreck.vx = 0.0; wreck.vz = 0.0
        wreck.hull = sim.outline(wreck); rammer.hull = sim.outline(rammer)
        val scoreBefore = rammer.score
        // Contact normal on wreck (c = wreck, q = rammer): choose n so relative closing > 0:
        // contact expects speed = (v_c - v_q)·n > 0. rammer moves +z -> (v_w - v_r) = -vz -> n = (0,-1) gives +720.
        sim.contact(wreck, rammer, 0.0, -1.0, 0.0, wreck.z - wreck.l * .8)
        assertEquals(0.0, wreck.hp, 0.0, "wreck HP stays 0 from ramming")
        assertEquals(scoreBefore, rammer.score, "ramming an already dead wreck gives zero HP-loss award points")
        assertTrue(wreck.z < 0.0 || wreck.vz != 0.0, "contact impulse transfers motion to wreck")
    }

    @Test
    fun `MENU dead car keeps legacy zero deformation behavior`() {
        val (sim, w) = rig(IronYardSimulation.State.MENU)
        repeat(5) {
            sim.time += 1.0
            sim.hit(w, nx = 0.0, nz = -1.0, px = w.x, pz = w.z + w.l * .9, speed = 700.0, slide = 0.0, closing = 700.0)
        }
        assertEquals(0.0, w.hp, 0.0)
        assertTrue(w.crush.values.all { it == 0.0 }, "MENU dead car crush stays untouched")
        assertTrue(w.parts.values.none { it.mesh?.dented == true }, "MENU dead car meshes stay undented")
        assertTrue(w.parts.values.none { it.free }, "MENU dead car parts do not eject")
    }
}
