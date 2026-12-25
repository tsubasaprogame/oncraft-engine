package org.oncraft.ironyard.demo

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Live hull mass reduction from ejected armor/panels and its momentum/accel effects. */
class IronYardLiveMassPhysicsTest {
    private fun armoredSolo(): Pair<IronYardSimulation, IronYardCar> {
        val sim = IronYardSimulation(7L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.PLAYING)
        sim.ready = 0.0
        val p = sim.cars[sim.sel]
        for (q in sim.cars) q.active = q === p
        sim.fit(p, 1, 9); sim.fit(p, 2, 9); sim.fit(p, 10, 9); sim.fit(p, 18, 9)
        sim.refreshLiveMass(p)
        return sim to p
    }

    private fun accel025(sim: IronYardSimulation, p: IronYardCar): Double {
        p.x = 0.0; p.z = 0.0; p.yaw = 0.0; p.vx = 0.0; p.vz = 0.0; p.hp = 100.0
        sim.keyDown("KeyW", false)
        var t = Double.NaN
        for (i in 1..600) {
            sim.drive(p, 1.0 / 120.0)
            if (hypot(p.vx, p.vz) * .072 >= 25.0) { t = i / 120.0; break }
        }
        sim.keyUp("KeyW")
        return t
    }

    @Test
    fun `detaching heavy bumper reduces PLAYING hull mass and MENU restores full mass`() {
        val (sim, p) = armoredSolo()
        val full = p.m
        assertEquals(p.fullMass, full, 1e-12)
        sim.eject(p, "mod_ram", 1.0, 1.0)
        assertTrue(p.m < full - .04, "heavy level-9 front ram sheds ~56 mass units (~84 kg): full=$full after=${p.m}")
        sim.setState(IronYardSimulation.State.MENU)
        sim.refreshLiveMass(p)
        assertEquals(full, p.m, 1e-12, "MENU keeps assembled spec mass for lab calibration")
    }

    @Test
    fun `shed mass improves launch acceleration while Coulomb braking stays unchanged`() {
        val (simFull, full) = armoredSolo()
        val fullT = accel025(simFull, full)
        val fullBrake = run {
            full.x = 0.0; full.z = 0.0; full.yaw = 0.0; full.vx = 0.0; full.vz = 875.0; full.hp = 100.0
            simFull.keyDown("KeyS", false)
            var n = 0
            while (n < 900) {
                simFull.drive(full, 1.0 / 120.0); n++
                if (full.vz <= 0.0) break
            }
            simFull.keyUp("KeyS")
            n
        }

        val (simStrip, strip) = armoredSolo()
        for (k in listOf("mod_ram", "mod_tail", "doorL", "doorR", "hood", "deck")) simStrip.eject(strip, k, 1.0, 1.0)
        val stripT = accel025(simStrip, strip)
        assertTrue(strip.m < full.m - .08, "stripped car mass meaningfully lower: ${strip.m} vs ${full.m}")
        assertTrue(stripT < fullT - .03, "lighter car launches faster: strip=$stripT s vs full=$fullT s")

        strip.vx = 0.0; strip.vz = 875.0; strip.yaw = 0.0; strip.hp = 100.0
        strip.susp = hashMapOf("FL" to 0.0, "FR" to 0.0, "BL" to 0.0, "BR" to 0.0)
        full.susp = hashMapOf("FL" to 0.0, "FR" to 0.0, "BL" to 0.0, "BR" to 0.0)
        strip.tires = hashMapOf("FL" to 1.0, "FR" to 1.0, "BL" to 1.0, "BR" to 1.0)
        full.tires = hashMapOf("FL" to 1.0, "FR" to 1.0, "BL" to 1.0, "BR" to 1.0)
        simFull.keyDown("KeyS", false)
        var nStrip = 0
        while (nStrip < 900) {
            simFull.drive(strip, 1.0 / 120.0); nStrip++
            if (strip.vz <= 0.0) break
        }
        simFull.keyUp("KeyS")
        assertEquals(fullBrake, nStrip, "tire-limited braking distance is independent of hull mass")
    }

    @Test
    fun `lighter stripped rammer imparts less impulse to stationary target`() {
        fun run(strip: Boolean): Triple<Double, Double, Double> {
            val sim = IronYardSimulation(7L)
            sim.reset(false, false)
            sim.setState(IronYardSimulation.State.PLAYING)
            sim.ready = 0.0
            val a = sim.cars[0]
            val b = sim.cars[1]
            for (c in sim.cars) c.active = c === a || c === b
            sim.fit(a, 1, 9); sim.fit(b, 1, 9)
            a.hp = 100.0; b.hp = 100.0
            if (strip) for (k in listOf("mod_ram", "doorL", "doorR", "hood")) sim.eject(a, k, 1.0, 1.0)
            a.x = 0.0; a.z = -160.0; a.yaw = 0.0; a.vx = 0.0; a.vz = 600.0
            b.x = 0.0; b.z = 0.0; b.yaw = 0.0; b.vx = 0.0; b.vz = 0.0
            sim.time = 10.0
            sim.contact(a, b, 0.0, 1.0, 0.0, -b.l * .8)
            return Triple(a.m, b.vz, abs(a.vz - 600.0))
        }
        val (mIntact, dvBIntact, lossVIntact) = run(false)
        val (mStrip, dvBStrip, lossVStrip) = run(true)
        assertTrue(mStrip < mIntact)
        assertTrue(dvBStrip < dvBIntact - 5.0, "lighter rammer pushes target less ($dvBStrip vs $dvBIntact)")
        assertTrue(lossVStrip > lossVIntact, "lighter rammer also sheds more of its own speed ($lossVStrip vs $lossVIntact)")
    }

    @Test
    fun `stock and mod skirt ejection does not double count skirt mass`() {
        val (sim, p) = armoredSolo()
        sim.eject(p, "skirtL", 1.0, 1.0)
        sim.eject(p, "mod_skirtL", 1.0, 1.0)
        val shedOneSide = p.fullMass - p.m
        assertEquals(.006 + .007 * p.setup.side, shedOneSide, 1e-9)
    }

    @Test
    fun `heavily stripped hull mass stays clamped above 75 percent and resets with fresh round`() {
        val (sim, p) = armoredSolo()
        for (k in listOf(
            "mod_ram", "mod_tail", "mod_skirtL", "mod_skirtR",
            "wheelFL", "wheelFR", "wheelBL", "wheelBR",
            "doorL", "doorR", "hood", "deck",
            "fenderL", "fenderR", "quarterL", "quarterR",
        )) sim.eject(p, k, 1.5, 1.0)
        sim.refreshLiveMass(p)
        assertTrue(p.m >= p.fullMass * .75 - 1e-9, "shed mass floor respected: ${p.m} vs full=${p.fullMass}")
        assertTrue(p.m < p.fullMass * .86, "heavily stripped car sheds well over a tenth of mass: ${p.m}")
        // Fresh round restores parts and full mass.
        sim.setState(IronYardSimulation.State.MENU)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.PLAYING)
        sim.refreshLiveMass(p)
        assertEquals(p.fullMass, p.m, 1e-9, "fresh reset restores all parts and full mass")
    }
}
