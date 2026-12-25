package org.oncraft.ironyard.demo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Derby armor durability, mount fatigue and energy absorption contracts (PLAYING vs MENU lab). */
class IronYardArmorPhysicsTest {
    private fun fresh(state: IronYardSimulation.State): IronYardSimulation {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(state)
        sim.ready = 0.0
        return sim
    }

    private fun bumper(c: IronYardCar, key: String): CarPart? = c.parts["mod_$key"] ?: c.parts[key]

    private fun frontDropHit(cfgF: Int, speed: Double): Int {
        val sim = fresh(IronYardSimulation.State.PLAYING)
        val a = sim.cars[0]
        sim.fit(a, 1, cfgF)
        for (h in 1..14) {
            a.x = 0.0; a.z = 0.0; a.yaw = 0.0; a.vx = 0.0; a.vz = 0.0
            sim.hit(a, 0.0, 1.0, 0.0, a.l * .85, speed, 0.0, speed)
            sim.time += .5
            val ram = bumper(a, "ram")
            if (ram == null || ram.free) return h
        }
        return -1
    }

    @Test
    fun `PLAYING front bumper durability scales monotonically with front armor`() {
        val d0 = frontDropHit(0, 700.0)
        val d4 = frontDropHit(4, 700.0)
        val d9 = frontDropHit(9, 700.0)
        assertTrue(d0 in 2..3, "light level-0 ram drops after 2-3 medium rams, got $d0")
        assertTrue(d4 in d0 + 1..6, "mid armor outlasts level 0 ($d4 > $d0)")
        assertTrue(d9 in 6..8, "max armor ram survives 6+ medium rams, got $d9")
        assertTrue(d0 < d4 && d4 < d9, "strictly monotonic durability: $d0 < $d4 < $d9")
    }

    @Test
    fun `PLAYING heavy slams still tear bumpers off while max armor survives the first hit`() {
        val d0 = frontDropHit(0, 1000.0)
        val d9 = frontDropHit(9, 1000.0)
        assertTrue(d0 in 1..2, "light bumper fails fast under 72 km/h class slams, got $d0")
        assertTrue(d9 in 3..5, "max armor survives several heavy slams but not forever, got $d9")
    }

    @Test
    fun `PLAYING mount fatigue degrades bumper shielding gradually and detachment removes it`() {
        fun lossWithWear(wear: Double, detach: Boolean): Double {
            val sim = fresh(IronYardSimulation.State.PLAYING)
            val a = sim.cars[0]
            sim.fit(a, 1, 9)
            val ram = bumper(a, "ram")!!
            ram.mount = doubleArrayOf(wear, wear)
            if (detach) ram.free = true
            a.x = 0.0; a.z = 0.0; a.yaw = 0.0
            val hp0 = a.hp
            sim.hit(a, 0.0, 1.0, 0.0, a.l * .85, 750.0, 0.0, 750.0)
            return hp0 - a.hp
        }
        val unworn = lossWithWear(0.0, false)
        val halfWorn = lossWithWear(.5, false)
        val dangling = lossWithWear(1.0, false)
        val detached = lossWithWear(1.0, true)
        assertTrue(halfWorn - unworn < 2.0, "half-fatigued brackets still hold bumper shielding: unworn=$unworn half=$halfWorn")
        assertTrue(dangling > halfWorn && detached > dangling,
            "protection degrades smoothly and detachment removes it: $unworn / $halfWorn / $dangling / $detached")
    }

    @Test
    fun `PLAYING side skirts survive repeated side hits according to side armor and reduce door load`() {
        fun sideRun(cfgSide: Int): Pair<List<Boolean>, Double> {
            val sim = fresh(IronYardSimulation.State.PLAYING)
            val v = sim.cars[0]
            sim.fit(v, 10, cfgSide)
            val attached = ArrayList<Boolean>()
            var firstLoss = 0.0
            for (h in 1..7) {
                v.x = 0.0; v.z = 0.0; v.yaw = 0.0; v.vx = 0.0; v.vz = 0.0
                val hp0 = v.hp
                sim.hit(v, -1.0, 0.0, v.x + v.w, 0.0, 800.0, 0.0, 800.0)
                if (h == 1) firstLoss = hp0 - v.hp
                val skirt = v.parts["mod_skirtL"] ?: v.parts["skirtL"]
                attached += skirt != null && !skirt.free
                sim.time += .5
                if (skirt == null || skirt.free) break
            }
            return attached to firstLoss
        }
        val (a0, l0) = sideRun(0)
        val (a5, _) = sideRun(5)
        val (a9, l9) = sideRun(9)
        assertEquals(1, a0.size, "side level 0 skirt survives first T-bone and tears off on second: $a0")
        assertTrue(a5.size >= 2, "side level 5 skirt survives at least 2 T-bones: $a5")
        assertTrue(a9.size >= 4, "max side armor skirt survives at least 4 T-bones: $a9")
        assertTrue(l9 < l0 - 4.0, "side armor on intact skirt reduces T-bone HP loss ($l9 vs $l0)")
    }

    @Test
    fun `off-center bumper hits stress struck bracket harder and hang on the other`() {
        val sim = fresh(IronYardSimulation.State.PLAYING)
        val a = sim.cars[0]
        sim.fit(a, 1, 0)
        a.x = 0.0; a.z = 0.0; a.yaw = 0.0
        sim.hit(a, 0.0, 1.0, .6 * a.w, a.l * .85, 700.0, 0.0, 700.0)
        val ram = bumper(a, "ram")!!
        val m = ram.mount!!
        assertTrue(m[0] > m[1] * 1.8, "near (left) bracket takes asymmetric load: ${m[0]} vs ${m[1]}")
        assertTrue(ram.hinge != null && !ram.free, "partially stressed bumper hangs on hinge instead of instant drop")
        assertEquals("L", if (m[0] >= m[1]) "L" else "R")
    }

    @Test
    fun `rear bumper durability also scales with rear armor in PLAYING`() {
        fun tailDropHits(cfgB: Int): Int {
            val sim = fresh(IronYardSimulation.State.PLAYING)
            val a = sim.cars[0]
            sim.fit(a, 2, cfgB)
            for (h in 1..12) {
                a.x = 0.0; a.z = 0.0; a.yaw = 0.0
                sim.hit(a, 0.0, -1.0, 0.0, -a.l * .85, 700.0, 0.0, 700.0)
                sim.time += .5
                val tail = bumper(a, "tail")
                if (tail == null || tail.free) return h
            }
            return -1
        }
        val t0 = tailDropHits(0)
        val t9 = tailDropHits(9)
        assertTrue(t0 in 2..4, "rear level 0 tail drops in 2-4 hits, got $t0")
        assertTrue(t9 >= t0 + 2, "rear level 9 tail outlasts level 0 ($t9 vs $t0)")
    }

    @Test
    fun `MENU crash lab mount calibration is unchanged from original formula`() {
        val menu = fresh(IronYardSimulation.State.MENU)
        val play = fresh(IronYardSimulation.State.PLAYING)
        val cm = menu.cars[0]
        val cp = play.cars[0]
        cm.x = 0.0; cm.z = 0.0; cm.yaw = 0.0
        cp.x = 0.0; cp.z = 0.0; cp.yaw = 0.0
        menu.hit(cm, 0.0, 1.0, 0.0, cm.l * .85, 450.0, 0.0, 450.0)
        play.hit(cp, 0.0, 1.0, 0.0, cp.l * .85, 450.0, 0.0, 450.0)
        val rm = bumper(cm, "ram")!!
        val rp = bumper(cp, "ram")!!
        assertTrue(!rm.free && !rp.free, "gentle 450 u/s hit bends brackets without dropping bumper")
        val mm = rm.mount!![0]
        val mp = rp.mount!![0]
        assertTrue(mm > 0.0 && mp > 0.0)
        // Expected ratio of mount strengths = strengthPlaying / strengthMenu at F=0.32.
        val expectedRatio = (2.0 + 2.6 * cm.setup.F) / (.73 + .64 * cm.setup.F)
        assertEquals(expectedRatio, mm / mp, .03, "MENU keeps .73+.64*level strength; PLAYING uses 2.0+2.6*level")
    }
}
