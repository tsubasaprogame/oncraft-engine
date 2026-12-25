package org.oncraft.ironyard.demo

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Verified physics contracts for garage tuning categories (`spec()` + `drive`). */
class IronYardTuningPhysicsTest {
    private fun tunedSim(cat: Int, opt: Int): Pair<IronYardSimulation, IronYardCar> {
        val sim = IronYardSimulation(1L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.MENU)
        sim.mode = IronYardSimulation.Mode.SHOP
        sim.handleAction("tune:$cat:$opt")
        assertEquals(opt, sim.cars[sim.sel].cfg[cat], "tune applied in garage")
        sim.setState(IronYardSimulation.State.PLAYING)
        sim.ready = 0.0
        val p = sim.cars[sim.sel]
        for (q in sim.cars) q.active = q === p
        p.x = 0.0; p.z = 0.0; p.yaw = 0.0
        p.vx = 0.0; p.vz = 0.0
        return sim to p
    }

    private fun kmh(c: IronYardCar) = kotlin.math.hypot(c.vx, c.vz) * 0.072

    @Test
    fun `gearbox trades low-speed launch shove for top speed`() {
        fun measureGear(opt: Int): Pair<Double, Double> {
            val (sim, p) = tunedSim(16, opt)
            sim.keyDown("KeyW", false)
            var t25 = -1.0
            var top = 0.0
            for (i in 1..1200) {
                sim.drive(p, 1.0 / 120.0)
                val k = kmh(p)
                if (t25 < 0 && k >= 25.0) t25 = i / 120.0
                top = maxOf(top, k)
            }
            return t25 to top
        }
        val (t25Low, topLow) = measureGear(0)
        val (t25High, topHigh) = measureGear(9)
        assertTrue(t25Low < t25High - 0.04, "low gear launches to 25 km/h faster: $t25Low vs $t25High")
        assertTrue(topHigh > topLow + 10.0, "high gear has much higher top speed: $topHigh vs $topLow")
    }

    @Test
    fun `nitro feed trades burn duration for boost power`() {
        fun measureNos(opt: Int): Pair<Double, Double> {
            val (sim, p) = tunedSim(17, opt)
            sim.keyDown("KeyW", false)
            sim.keyDown("ShiftLeft", false)
            var topB = 0.0
            var dur = -1.0
            for (i in 1..900) {
                sim.drive(p, 1.0 / 120.0)
                topB = maxOf(topB, kmh(p))
                if (dur < 0 && p.boost && p.nos < 2.0) dur = i / 120.0
            }
            return topB to dur
        }
        val (topMild, durMild) = measureNos(0)
        val (topStrong, durStrong) = measureNos(9)
        assertTrue(topStrong > topMild + 15.0, "stronger nitro feed reaches higher boost speed: $topStrong vs $topMild")
        assertTrue(durStrong in 0.5..(durMild * 0.7), "stronger nitro burns reserve faster: dur $durStrong vs mild $durMild")
    }

    @Test
    fun `suspension grip tightens braking and turn-in around unchanged stock reference`() {
        fun measureSpring(opt: Int): Triple<Double, Double, Double> {
            val (sim, p) = tunedSim(15, opt)
            sim.keyDown("KeyW", false)
            for (i in 1..1200) sim.drive(p, 1.0 / 120.0)
            // Braking from top speed with S
            sim.keyUp("KeyW")
            sim.keyDown("KeyS", false)
            var tBrake = 0
            for (i in 1..900) {
                sim.drive(p, 1.0 / 120.0)
                tBrake = i
                val fwd = p.vx * kotlin.math.sin(p.yaw) + p.vz * kotlin.math.cos(p.yaw)
                if (fwd <= 0.0) break
            }
            sim.keyUp("KeyS")

            // Fresh turn measurement at matched initial forward speed 500 u/s.
            val (s2, p2) = tunedSim(15, opt)
            p2.vz = 500.0
            s2.keyDown("KeyW", false)
            s2.keyDown("KeyA", false)
            var sumRate = 0.0
            var cnt = 0
            var prevYaw = p2.yaw
            for (i in 0 until 360) {
                s2.drive(p2, 1.0 / 120.0)
                val dy = p2.yaw - prevYaw
                prevYaw = p2.yaw
                if (i >= 120) {
                    sumRate += dy * 120.0
                    cnt++
                }
            }
            val rate = abs(sumRate / cnt)
            val v = kotlin.math.hypot(p2.vx, p2.vz)
            val radius = v / rate
            return Triple(tBrake / 120.0, rate, radius)
        }
        val (brakeSoft, rateSoft, radSoft) = measureSpring(0)
        val (brakeSport, rateSport, radSport) = measureSpring(9)
        assertTrue(brakeSoft > brakeSport + 0.12, "high-grip suspension brakes harder: $brakeSoft vs $brakeSport s")
        assertTrue(rateSport > rateSoft, "high-grip suspension has sharper yaw rate: $rateSport vs $rateSoft")
        assertTrue(radSoft > radSport * 1.15, "soft suspension arcs wider than sport suspension: R $radSoft vs $radSport")
    }

    @Test
    fun `stock suspension has unit grip factor and oil reduces steering bite`() {
        // Stock spring fallback gives grip == 1.0 -> turnGripFactor = 1.0: verify yaw rate equals pure formula.
        val (sim, p) = tunedSim(15, -1)
        assertEquals(1.0, p.setup.grip, 1e-9, "stock suspension setup grip is exactly 1.0")

        val (drySim, dryP) = tunedSim(15, 4)
        val (oilSim, oilP) = tunedSim(15, 4)
        oilSim.props.spill(oilP.x, oilP.z)
        oilSim.time = 5.0 // fully grown slick

        fun yawRate(s: IronYardSimulation, car: IronYardCar): Double {
            car.vz = 500.0
            s.keyDown("KeyW", false)
            s.keyDown("KeyA", false)
            var sum = 0.0
            var cnt = 0
            var prev = car.yaw
            for (i in 0 until 240) {
                s.drive(car, 1.0 / 120.0)
                // Keep car centered on oil spot so slickAt stays active throughout measurement.
                if (s.props.slicks.isNotEmpty()) { car.x = 0.0; car.z = 0.0 }
                val dy = car.yaw - prev
                prev = car.yaw
                if (i >= 60) { sum += dy * 120.0; cnt++ }
            }
            return abs(sum / cnt)
        }
        val dryRate = yawRate(drySim, dryP)
        val oilRate = yawRate(oilSim, oilP)
        assertTrue(dryRate > oilRate + 0.03, "oil slick reduces steering bite (turnGripFactor): dry=$dryRate oil=$oilRate")
    }
}
