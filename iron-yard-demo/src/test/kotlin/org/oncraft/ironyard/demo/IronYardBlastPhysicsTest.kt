package org.oncraft.ironyard.demo

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Physics of fuel-barrel blasts, blast cooldown independence and oil-slick sliding. */
class IronYardBlastPhysicsTest {
    private fun blastCar(): Pair<IronYardSimulation, IronYardCar> {
        val sim = IronYardSimulation(5L)
        sim.reset(false, false)
        val c = sim.cars[sim.sel]
        for (q in sim.cars) q.active = q === c
        sim.props.live.clear()
        sim.props.bits.clear()
        sim.props.blasts.clear()
        sim.props.slicks.clear()
        c.x = 0.0; c.z = 0.0; c.yaw = 0.0
        c.vx = 0.0; c.vz = 0.0
        c.hp = 100.0; c.hop = 0.0; c.up = 0.0
        c.rollV = 0.0; c.roll = 0.0; c.pitchV = 0.0; c.pitch = 0.0
        c.lastBlastTime = -10.0
        return sim to c
    }

    @Test
    fun `blast damage bypasses bumper zone cooldown and does not block later bumper hits`() {
        val (sim, p) = blastCar()
        p.active = true
        sim.setState(IronYardSimulation.State.PLAYING)
        sim.time = 5.0
        sim.hit(p, 1.0, 0.0, p.x - p.w, 0.0, 500.0, 10.0, 500.0)
        val afterBumper = p.hp
        assertTrue(afterBumper < 100.0)

        // Point-blank side blast 0.1s later lands despite 0.24s PLAYING zone cooldown.
        sim.time = 5.1
        sim.props.explode(-60.0, 0.0, null)
        val blastLoss = afterBumper - p.hp
        assertTrue(blastLoss > 20.0, "blast at 60u must deal real damage despite recent bumper hit, got $blastLoss")

        // Blast did not consume bumper zone cooldown: at 5.26 (> 5.0 + 0.24) bumper slam lands again.
        val afterBlast = p.hp
        sim.time = 5.26
        sim.hit(p, 1.0, 0.0, p.x - p.w, 0.0, 500.0, 10.0, 500.0)
        assertTrue(p.hp < afterBlast - 5.0, "follow-up bumper ram still deals damage after explosion")
    }

    @Test
    fun `simultaneous overlapping blasts on one car are limited by dedicated blast gate`() {
        val (sim, c) = blastCar()
        c.active = true
        sim.setState(IronYardSimulation.State.PLAYING)
        sim.time = 10.0
        sim.props.explode(-40.0, 0.0, null)
        val hpAfterFirst = c.hp
        assertTrue(hpAfterFirst < 90.0, "first blast hurts, got hp=$hpAfterFirst")

        sim.props.explode(-40.0, 5.0, null)
        sim.props.explode(-35.0, -5.0, null)
        assertEquals(hpAfterFirst, c.hp, 1e-9, "two more blasts in the same tick add zero extra HP")

        // After blast interval (0.22s) a fresh blast damages again.
        sim.time += 0.24
        sim.props.explode(-40.0, 0.0, null)
        assertTrue(c.hp < hpAfterFirst - 5.0, "blast after 0.24s interval damages again")
    }

    @Test
    fun `blast kick damage and lift decay with distance and push away from blast`() {
        val dists = listOf(30.0, 110.0, 210.0)
        val kicks = ArrayList<Double>()
        val losses = ArrayList<Double>()
        for (d in dists) {
            val (sim, c) = blastCar()
            c.active = true
            sim.props.explode(-d, 0.0, null) // blast on -x side -> car must move toward +x
            kicks += c.vx
            losses += (100.0 - c.hp)
            assertTrue(c.vz == 0.0 || abs(c.vz) < 1e-6, "side blast with vz=0 pushes purely along x")
            assertTrue(c.vx > 0.0, "blast on -x side pushes car toward +x")
            assertTrue(c.up > 0.0, "blast lifts car upward immediately")
        }
        assertTrue(kicks[0] > kicks[1] && kicks[1] > kicks[2], "blast kick decreases with distance: $kicks")
        assertTrue(losses[0] > losses[1] && losses[1] > losses[2], "blast damage decreases with distance: $losses")
        assertTrue(losses[1] > 8.0, "blast at 110u deals meaningful mid-range damage, got ${losses[1]}")
    }

    @Test
    fun `side blast roll torque reinforces same rotation convention as direct hit`() {
        val (simA, a) = blastCar()
        a.active = true
        simA.setState(IronYardSimulation.State.PLAYING)
        simA.time = 20.0
        simA.props.explode(-70.0, 0.0, null)
        val blastRollV = a.rollV

        // Equivalent direct hit from blast side (-x): hit normal points toward impactor (-x) -> nx = -1.
        val (simB, b) = blastCar()
        b.active = true
        simB.setState(IronYardSimulation.State.PLAYING)
        simB.time = 20.0
        simB.hit(b, -1.0, 0.0, b.x - b.w, 0.0, 500.0, 0.0, 500.0)
        val hitRollV = b.rollV

        assertTrue(abs(blastRollV) > 10.0, "blast imparts non-trivial roll angular velocity, got $blastRollV")
        assertTrue(blastRollV * hitRollV > 0.0, "blast rollV ($blastRollV) and direct side-hit rollV ($hitRollV) share sign")
    }

    @Test
    fun `spilled oil reduces lateral friction ceiling so sideways slides last longer`() {
        val sim = IronYardSimulation(4L)
        sim.setState(IronYardSimulation.State.PAUSED)
        val car = sim.cars[sim.sel]
        car.hp = 100.0
        val results = HashMap<String, Pair<Double, Double>>()
        for (mode in listOf("dry", "oil")) {
            car.x = 0.0; car.z = 0.0; car.yaw = 0.0
            car.vx = 400.0; car.vz = 0.0
            sim.props.slicks.clear()
            sim.time = 10.0
            if (mode == "oil") sim.props.spill(0.0, 0.0)
            sim.time = 12.0 // slick fully grown after 1.6s spread time
            var dist = 0.0
            var px = car.x
            var pz = car.z
            repeat(60) {
                sim.drive(car, 1.0 / 120.0)
                dist += hypot(car.x - px, car.z - pz)
                px = car.x; pz = car.z
            }
            results[mode] = dist to car.vx
        }
        val dry = results["dry"]!!
        val oil = results["oil"]!!
        assertTrue(oil.first > dry.first * 1.2, "oil slide must travel >20% further than dry slide: oil=${oil.first} dry=${dry.first}")
        assertTrue(oil.second > dry.second + 10.0, "oil slide keeps lateral velocity longer: oil vx=${oil.second} dry vx=${dry.second}")
    }

    @Test
    fun `high speed direct ram ruptures fuel drum and triggers blast chain`() {
        val sim = IronYardSimulation(3L)
        sim.reset(false, false)
        val c = sim.cars[sim.sel]
        val drum = sim.props.props.first { it.type == "DRUMX" }
        for (q in sim.cars) q.active = q === c
        val bx = drum.p0[0]
        val bz = drum.p0[2]
        val rl = hypot(bx, bz)
        val dirX = bx / rl
        val dirZ = bz / rl
        c.yaw = Math.atan2(dirX, dirZ)
        c.x = bx - dirX * 180.0
        c.z = bz - dirZ * 180.0
        c.vx = dirX * 650.0
        c.vz = dirZ * 650.0
        c.hp = 100.0
        repeat(60) { sim.solve(1.0 / 120.0) }
        assertTrue(drum.broken, "fuel drum ruptures on a direct ~47 km/h ram")
        assertTrue(sim.props.blasts.isNotEmpty(), "ruptured fuel drum triggers explosion(s)")
    }
}
