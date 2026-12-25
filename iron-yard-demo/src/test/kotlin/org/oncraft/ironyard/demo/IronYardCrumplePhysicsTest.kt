package org.oncraft.ironyard.demo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Crumple-zone bottoming stiffness and shortened collision hull physics. */
class IronYardCrumplePhysicsTest {
    private fun freshSim(state: IronYardSimulation.State = IronYardSimulation.State.PLAYING): IronYardSimulation {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(state)
        sim.ready = 0.0
        return sim
    }

    private fun cross(o: DoubleArray, a: DoubleArray, b: DoubleArray): Double =
        (a[0] - o[0]) * (b[1] - o[1]) - (a[1] - o[1]) * (b[0] - o[0])

    @Test
    fun `collision outline stays convex and simple across extreme crush and bumper states`() {
        val sim = freshSim()
        val c = sim.cars[0]
        for (cfgF in listOf(-1, 0, 6, 9)) {
            for (ramFree in listOf(false, true)) {
                sim.fit(c, 1, cfgF)
                val ram = c.parts["mod_ram"] ?: c.parts["ram"]
                if (ram != null) ram.free = ramFree
                for (crushF in listOf(0.0, 8.0, 16.0, 21.0, 30.0)) {
                    for (fold in listOf(0.0, 10.0, 21.0, 30.0)) {
                        c.crush["F"] = crushF; c.crush["FL"] = fold; c.crush["FR"] = fold * .8
                        c.crush["B"] = crushF * .7; c.crush["BL"] = fold * .6; c.crush["BR"] = fold * .4
                        c.yaw = .41; c.x = 30.0; c.z = -20.0
                        val hull = sim.outline(c)
                        assertEquals(8, hull.size)
                        var pos = 0; var neg = 0
                        for (i in hull.indices) {
                            val cr = cross(hull[i], hull[(i + 1) % 8], hull[(i + 2) % 8])
                            if (cr > 1e-6) pos++ else if (cr < -1e-6) neg++
                        }
                        assertTrue(pos == 0 || neg == 0, "outline stays convex for SAT (pos=$pos neg=$neg, crush=$crushF)")
                    }
                }
            }
        }
    }

    @Test
    fun `collision hull nose shortens physically when bumper tears off and nose crumples`() {
        val sim = freshSim()
        val c = sim.cars[0]
        c.x = 0.0; c.z = 0.0; c.yaw = 0.0
        fun frontZ(): Double = sim.outline(c).maxOf { it[1] }
        val freshFront = frontZ()
        sim.cars[0].parts["ram"]!!.free = true
        val ramOffFront = frontZ()
        c.crush["F"] = 16.0
        val crumpledFront = frontZ()
        assertTrue(ramOffFront < freshFront - 5.0, "missing bumper shortens physical front face ($freshFront -> $ramOffFront)")
        assertTrue(crumpledFront < ramOffFront - 14.0, "crush 16 shortens physical front face by ~16 ($ramOffFront -> $crumpledFront)")

        // SAT overlap contact triggers at closer center distance for crushed nose pair than fresh pair.
        fun contactDistance(crushed: Boolean): Double {
            val s = freshSim()
            val a = s.cars[0]; val b = s.cars[1]
            a.x = 0.0; a.z = 0.0; a.yaw = 0.0
            b.x = 0.0; b.z = 400.0; b.yaw = Math.PI
            if (crushed) {
                for (car in listOf(a, b)) {
                    (car.parts["mod_ram"] ?: car.parts["ram"])?.let { it.free = true }
                    car.crush["F"] = 15.0
                }
            }
            a.hull = s.outline(a); b.hull = s.outline(b)
            var z = 400.0
            while (z > 100.0) {
                b.z = z
                if (s.overlap(a, b) != null) return z
                z -= .5
            }
            error("cars never overlapped")
        }
        val dFresh = contactDistance(false)
        val dCrushed = contactDistance(true)
        assertTrue(dCrushed < dFresh - 40.0,
            "crumpled bumper-less pair makes contact at closer centers ($dFresh vs $dCrushed)")
    }

    private fun singleFrontLoss(state: IronYardSimulation.State, crushF: Double, ramOn: Boolean): Double {
        val sim = freshSim(state)
        val c = sim.cars[0]
        if (!ramOn) (c.parts["mod_ram"] ?: c.parts["ram"])?.let { it.free = true }
        c.crush["F"] = crushF
        c.x = 0.0; c.z = 0.0; c.yaw = 0.0
        val hp0 = c.hp
        sim.hit(c, 0.0, 1.0, 0.0, c.l * .8, 750.0, 0.0, 750.0)
        return hp0 - c.hp
    }

    @Test
    fun `PLAYING crumple bottoming increases load progressively once crush saturates`() {
        val freshBare = singleFrontLoss(IronYardSimulation.State.PLAYING, 0.0, false)
        val midBare = singleFrontLoss(IronYardSimulation.State.PLAYING, 8.0, false)
        val fullBare = singleFrontLoss(IronYardSimulation.State.PLAYING, 17.0, false)
        val fullRam = singleFrontLoss(IronYardSimulation.State.PLAYING, 17.0, true)
        assertTrue(midBare > freshBare && midBare < fullBare, "progressive stiffening: $freshBare < $midBare < $fullBare")
        assertEquals(1.38, fullBare / freshBare, .03, "bottomed bare nose transmits ~38% more chassis load")
        assertEquals(1.22, fullRam / singleFrontLoss(IronYardSimulation.State.PLAYING, 0.0, true), .03,
            "intact bumper buffers bottom-out penalty (~22%)")

        // Multi-hit escalation once crumple saturates (no infinite flatline from hit 4).
        val sim = freshSim(IronYardSimulation.State.PLAYING)
        val c = sim.cars[0]
        (c.parts["mod_ram"] ?: c.parts["ram"])?.free = true
        val losses = mutableListOf<Double>()
        repeat(5) {
            val hp0 = c.hp
            sim.hit(c, 0.0, 1.0, 0.0, c.l * .85, 700.0, 0.0, 700.0)
            losses += hp0 - c.hp
            sim.time += .5
            c.hp = 100.0
        }
        assertTrue(losses[3] > losses[0] * 1.4, "late hits on bottomed-out bare nose hurt more than fresh nose: $losses")
    }

    @Test
    fun `PLAYING nose crumple stroke accumulates progressively slower than MENU lab`() {
        fun crushAfterTwoHits(state: IronYardSimulation.State): Double {
            val sim = freshSim(state)
            val c = sim.cars[0]
            for (k in 0..1) {
                c.x = 0.0; c.z = 0.0; c.yaw = 0.0
                sim.hit(c, 0.0, 1.0, 0.0, c.l * .85, 650.0, 0.0, 650.0)
                sim.time += .5
            }
            return c.crush["F"] ?: 0.0
        }
        val menuCrush = crushAfterTwoHits(IronYardSimulation.State.MENU)
        val playCrush = crushAfterTwoHits(IronYardSimulation.State.PLAYING)
        assertTrue(menuCrush > 5.0 && playCrush > 1.5, "both accumulate real crush: menu=$menuCrush play=$playCrush")
        val ratio = playCrush / menuCrush
        assertTrue(ratio in .42..0.62, "PLAYING crumple rate (~4.6/9 of MENU) keeps stroke progressive over 4-5 hits: ratio=$ratio")
    }

    @Test
    fun `MENU crash lab ignores crush bottoming factor`() {
        val l0 = singleFrontLoss(IronYardSimulation.State.MENU, 0.0, false)
        val l17 = singleFrontLoss(IronYardSimulation.State.MENU, 17.0, false)
        assertEquals(l0, l17, 1e-9, "MENU lab loss unchanged by preset crush level")
    }
}
