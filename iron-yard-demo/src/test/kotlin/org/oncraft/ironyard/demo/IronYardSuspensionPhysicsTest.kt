package org.oncraft.ironyard.demo

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Vertical suspension, body roll/pitch springs and landing load-transfer physics. */
class IronYardSuspensionPhysicsTest {
    private fun soloDriveCar(state: IronYardSimulation.State): Pair<IronYardSimulation, IronYardCar> {
        val sim = IronYardSimulation()
        sim.reset(false, false)
        sim.setState(state)
        sim.ready = 0.0
        val p = sim.cars[sim.sel]
        for (q in sim.cars) q.active = q === p
        p.x = 0.0; p.z = 0.0; p.yaw = 0.0
        p.vx = 0.0; p.vz = 0.0
        p.hp = 100.0
        return sim to p
    }

    @Test
    fun `PLAYING braking dive and launch squat are livelier while MENU pitch cap stays 4 deg`() {
        fun peakPitch(keys: List<String>, v0: Double): Double {
            val (sim, p) = soloDriveCar(IronYardSimulation.State.PLAYING)
            p.vz = v0
            for (k in keys) sim.keyDown(k, false)
            var peak = 0.0
            repeat(120) {
                sim.drive(p, 1.0 / 120.0)
                if (abs(p.pitch) > abs(peak)) peak = p.pitch
                assertTrue(abs(p.pitch) <= 9.0 + 1e-9, "PLAYING pitch never exceeds +-9 deg clamp")
            }
            return peak
        }
        // Positive pitch = nose-down (braking), negative pitch = nose-up squat (launch).
        assertTrue(peakPitch(listOf("KeyS"), 875.0) > 2.5, "braking dive visibly compresses front springs")
        assertTrue(peakPitch(listOf("KeyW"), 0.0) < -1.6, "launch squat lifts nose with negative pitch")
        assertTrue(peakPitch(listOf("Space"), 875.0) > 2.4, "handbrake pitches nose forward")

        // MENU keeps original +-4.0 deg pitch cap.
        val (menuSim, mp) = soloDriveCar(IronYardSimulation.State.MENU)
        mp.pitchV = 500.0
        repeat(20) {
            menuSim.drive(mp, 1.0 / 120.0)
            assertTrue(abs(mp.pitch) <= 4.0 + 1e-9, "MENU pitch stays capped at +-4 deg")
        }
    }

    @Test
    fun `hard side contact rolls body and lifts chassis within wider PLAYING clamp`() {
        val (sim, target) = soloDriveCar(IronYardSimulation.State.PLAYING)
        val hitter = sim.cars.first { it !== target }
        hitter.x = -200.0; hitter.z = 0.0; hitter.yaw = Math.PI / 2
        hitter.vx = 650.0; hitter.vz = 0.0
        target.x = 0.0; target.z = 0.0; target.yaw = 0.0
        target.vx = 0.0; target.vz = 0.0
        sim.contact(hitter, target, 1.0, 0.0, target.x - target.w, target.z)
        var maxRoll = 0.0
        var maxHop = 0.0
        repeat(120) {
            // Advance chassis response without new AI decisions on target by calling drive on parked target.
            target.vx = target.vx * .9; target.vz = 0.0 // keep target from running off while measuring springs
            sim.drive(target, 1.0 / 120.0)
            maxRoll = maxOf(maxRoll, abs(target.roll))
            maxHop = maxOf(maxHop, target.hop)
            assertTrue(abs(target.roll) <= 13.0 + 1e-9, "roll never exceeds +-13 deg clamp")
        }
        assertTrue(maxRoll in 5.0..13.0, "hard side slam visibly rolls body 5-13 deg (got $maxRoll)")
        assertTrue(maxHop > 2.0, "hard side slam lifts chassis off asphalt (got hop=$maxHop)")
    }

    @Test
    fun `landing load scales with drop height and moderate drops leave tires intact`() {
        fun drop(h0: Double): Triple<Double, Double, Double> {
            val (sim, p) = soloDriveCar(IronYardSimulation.State.PLAYING)
            p.hop = h0; p.up = 0.0; p.pitch = 0.0; p.roll = 0.0
            var landTick = -1
            var secondHop = 0.0
            repeat(240) {
                sim.drive(p, 1.0 / 120.0)
                if (landTick < 0 && p.hop == 0.0) landTick = it
                if (landTick >= 0 && it - landTick <= 15) secondHop = maxOf(secondHop, p.hop)
            }
            val minTire = p.tires.values.min()
            val sumSus = p.susp.values.sum()
            return Triple(sumSus, minTire, secondHop)
        }
        val (susLow, tireLow, _) = drop(30.0)
        val (susHigh, tireHigh, secondHopHigh) = drop(140.0)
        assertTrue(tireLow >= .999 && tireHigh >= .99 || susHigh > susLow, "drop setup sanity")
        assertTrue(tireLow >= .999, "small 30u drop does not nick tires (got $tireLow)")
        assertTrue(susHigh > susLow * 4.0, "bigger drop compresses suspension more (low=$susLow high=$susHigh)")
        assertTrue(secondHopHigh < 4.5, "shock absorbers suppress pogo bounce on landing (secondHop=$secondHopHigh)")
    }

    @Test
    fun `nose-down landing loads front suspension more than rear`() {
        val (sim, p) = soloDriveCar(IronYardSimulation.State.PLAYING)
        p.hop = 1.0
        p.up = -320.0 // immediate touchdown at high vertical speed
        p.pitch = 6.0 // nose-down attitude at impact
        sim.drive(p, 1.0 / 120.0)
        val front = (p.susp["FL"] ?: 0.0) + (p.susp["FR"] ?: 0.0)
        val rear = (p.susp["BL"] ?: 0.0) + (p.susp["BR"] ?: 0.0)
        assertTrue(p.hop == 0.0, "car touched ground")
        assertTrue(front > rear * 1.2 && rear > 0.0, "nose-down landing loads front struts harder than rear: F=$front R=$rear")
    }
}
