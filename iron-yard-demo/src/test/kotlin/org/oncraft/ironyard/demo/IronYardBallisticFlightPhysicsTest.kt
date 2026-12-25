package org.oncraft.ironyard.demo

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Ballistic flight in PLAYING: conserved horizontal velocity, no mid-air steering or braking. */
class IronYardBallisticFlightPhysicsTest {

    private fun flyer(state: IronYardSimulation.State = IronYardSimulation.State.PLAYING, up0: Double = 220.0): Pair<IronYardSimulation, IronYardCar> {
        val sim = IronYardSimulation(41L)
        sim.reset(false, false)
        sim.setState(state)
        sim.ready = 0.0
        sim.dry = true
        val c = sim.cars[sim.sel]
        for (q in sim.cars) q.active = q === c
        c.x = 0.0; c.z = 0.0; c.yaw = 0.0; c.vx = 0.0; c.vz = 800.0; c.turn = 0.0; c.hp = 100.0
        c.hop = 30.0; c.up = up0
        return sim to c
    }

    @Test
    fun `airborne throttle and service brake cannot change horizontal velocity vector`() {
        val (simW, w) = flyer()
        simW.keyDown("KeyW", false)
        val (simS, s) = flyer()
        simS.keyDown("KeyS", false)
        val (simB, b) = flyer()
        simB.keyDown("Space", false)

        // 0.5s natural ballistic rise from up=220 under gravity 670 -> still airborne (hop > 0).
        repeat(60) {
            simW.drive(w, 1.0 / 120.0)
            simS.drive(s, 1.0 / 120.0)
            simB.drive(b, 1.0 / 120.0)
        }
        assertTrue(w.hop > 0.0, "car naturally stays airborne through 0.5s arc (hop=${w.hop})")
        assertEquals(800.0, hypot(w.vx, w.vz), 1e-6, "W throttle in mid-air does not rocket car faster")
        assertEquals(w.vx, s.vx, 1e-6, "S brake in mid-air does not slow horizontal velocity")
        assertEquals(w.vz, s.vz, 1e-6)
        assertEquals(w.vz, b.vz, 1e-6, "Space handbrake in mid-air cannot brake ballistic horizontal motion")
    }

    @Test
    fun `steering in mid-air produces zero heading or path curvature while ground steering works`() {
        val (simA, a) = flyer()
        val (simIdle, idle) = flyer()
        a.vx = 260.0; idle.vx = 260.0
        simA.keyDown("KeyA", false)
        repeat(60) {
            simA.drive(a, 1.0 / 120.0)
            simIdle.drive(idle, 1.0 / 120.0)
        }
        assertEquals(idle.yaw, a.yaw, 1e-9, "airborne steering cannot turn chassis heading without tires on ground")
        assertEquals(idle.vx, a.vx, 1e-9, "airborne path does not curve from steering")
        assertEquals(idle.vz, a.vz, 1e-9)

        // Same steering on ground yaws hull normally.
        val (simG, g) = flyer(up0 = 0.0)
        g.hop = 0.0
        simG.keyDown("KeyA", false)
        repeat(60) { simG.drive(g, 1.0 / 120.0) }
        assertTrue(abs(g.yaw) > .5, "grounded car steers normally ($g.yaw)")
    }

    @Test
    fun `impact spin persists in flight while world velocity vector stays conserved`() {
        val (sim, c) = flyer(up0 = 250.0)
        c.vx = 200.0; c.vz = 700.0; c.turn = 3.0
        val sp0 = hypot(c.vx, c.vz)
        val y0 = c.yaw
        repeat(48) { sim.drive(c, 1.0 / 120.0) } // 0.4s
        assertTrue(abs(c.yaw - y0) > .4, "residual angular momentum keeps chassis rotating in air ($c.yaw)")
        assertEquals(sp0, hypot(c.vx, c.vz), 1e-6, "horizontal speed magnitude conserved in world frame despite yaw rotation")
    }

    @Test
    fun `wheels spin up in air under throttle and ground traction resumes on landing`() {
        val (simW, w) = flyer()
        val (simN, n) = flyer()
        simW.keyDown("KeyW", false)
        repeat(36) { // 0.3s, still well above ground
            simW.drive(w, 1.0 / 120.0)
            simN.drive(n, 1.0 / 120.0)
        }
        assertTrue(w.spin > n.spin + 5.0, "airborne W spins unloaded wheels faster than rolling spin (${w.spin} vs ${n.spin})")

        // Let car land naturally: ground braking traction S must work again on asphalt.
        repeat(120) { simW.drive(w, 1.0 / 120.0) }
        assertEquals(0.0, w.hop, 0.0, "car touched back down after ballistic arc")
        assertTrue(w.vz > 750.0, "landed car retains ballistic forward speed on asphalt (${w.vz})")
        simW.keyUp("KeyW"); simW.keyDown("KeyS", false)
        val vzGroundStart = w.vz
        repeat(60) { simW.drive(w, 1.0 / 120.0) }
        assertTrue(w.vz < vzGroundStart - 300.0, "ground S braking grips again after touchdown ($vzGroundStart -> ${w.vz})")
    }

    @Test
    fun `MENU crash lab retains legacy airborne lateral decay instead of PLAYING conservation`() {
        val (simM, m) = flyer(state = IronYardSimulation.State.MENU)
        m.vx = 300.0; m.vz = 700.0
        val (simP, p) = flyer(state = IronYardSimulation.State.PLAYING)
        p.vx = 300.0; p.vz = 700.0
        repeat(60) {
            simM.drive(m, 1.0 / 120.0)
            simP.drive(p, 1.0 / 120.0)
        }
        // MENU lab damps lateral slip even at hop>2 via .3 multiplier; PLAYING conserves vector.
        assertTrue(abs(m.vx - 300.0) > 50.0, "MENU keeps legacy airborne lateral decay (vx=${m.vx})")
        assertEquals(300.0, p.vx, 1e-6, "PLAYING ballistic flight preserves lateral world velocity component")
    }
}
