package org.oncraft.ironyard.demo

import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Isolated car-vs-arena-prop impulse and structural damage contracts. */
class IronYardPropImpactPhysicsTest {
    private class RunResult(
        val carLoss: Double,
        val speedDropVsControl: Double,
        val propBroken: Boolean,
        val propHp: Double,
        val frontDamage: Double,
        val frontCrush: Double,
        val propGoneFromLive: Boolean,
    )

    private fun runInto(kind: String?, speed: Double, ticks: Int = 40, state: IronYardSimulation.State = IronYardSimulation.State.PLAYING): RunResult {
        val sim = IronYardSimulation(11L)
        sim.reset(false, false)
        sim.setState(state)
        sim.ready = 0.0
        val p = sim.cars[sim.sel]
        for (q in sim.cars) q.active = q === p

        var target: IronYardProps.Body? = null
        if (kind != null) {
            target = sim.props.live.firstOrNull { it.ownerProp?.type == kind }
        }
        var idx = 0
        for (b in sim.props.live.toList()) {
            if (b !== target) {
                b.C[0] = 5000.0 + (idx++) * 50.0; b.C[2] = 5000.0; b.awake = false
            }
        }
        for (b in sim.props.bits) {
            b.C[0] += 8000.0; b.C[2] += 8000.0; b.awake = false
        }

        p.x = 0.0; p.z = -200.0; p.yaw = 0.0; p.vx = 0.0; p.vz = speed; p.turn = 0.0; p.hp = 100.0
        p.engine = 0.0
        val hp0 = p.hp

        if (target != null) {
            target.C[0] = 0.0; target.C[2] = 0.0; target.C[1] = 30.0
            target.V.fill(0.0)
            target.awake = false
        }

        repeat(ticks) { sim.solve(1.0 / 120.0) }
        val endSpeed = hypot(p.vx, p.vz)
        // Reference coasting run without any prop in arena to isolate impact impulse from drag.
        var endControl = endSpeed
        if (kind != null) {
            val ctrl = IronYardSimulation(11L)
            ctrl.reset(false, false)
            ctrl.setState(state)
            ctrl.ready = 0.0
            val cp = ctrl.cars[ctrl.sel]
            for (q in ctrl.cars) q.active = q === cp
            for (b in ctrl.props.live) { b.C[0] = 9000.0; b.C[2] = 9000.0; b.awake = false }
            for (b in ctrl.props.bits) { b.C[0] += 12000.0; b.C[2] += 12000.0; b.awake = false }
            cp.x = 0.0; cp.z = -200.0; cp.yaw = 0.0; cp.vx = 0.0; cp.vz = speed; cp.turn = 0.0; cp.hp = 100.0
            cp.engine = 0.0
            repeat(ticks) { ctrl.solve(1.0 / 120.0) }
            endControl = hypot(cp.vx, cp.vz)
        }
        val pr = target?.ownerProp
        return RunResult(
            carLoss = hp0 - p.hp,
            speedDropVsControl = endControl - endSpeed,
            propBroken = pr?.broken ?: false,
            propHp = pr?.hp ?: 0.0,
            frontDamage = p.damage["F"] ?: 0.0,
            frontCrush = p.crush["F"] ?: 0.0,
            propGoneFromLive = target != null && target !in sim.props.live,
        )
    }

    @Test
    fun `plastic cone rockets away without slowing car meaningfully or dealing damage`() {
        val r = runInto("CONE", 1000.0)
        assertEquals(0.0, r.carLoss, 1e-9, "plastic cone never deals crash damage")
        assertTrue(r.speedDropVsControl < 22.0, "plastic cone barely slows a 1.5t car: drop=${r.speedDropVsControl}")
        assertTrue(!r.propBroken, "plastic cone stays intact")
    }

    @Test
    fun `oil drum hit deals modest structural load and deformation compared to zero before`() {
        val drum = runInto("DRUM", 1000.0)
        assertTrue(drum.carLoss in 1.0..12.0, "steel drum ram now dents hood modestly, got ${drum.carLoss}")
        assertTrue(drum.frontDamage > 0.0, "zone damage F recorded from drum impact")
        assertTrue(drum.frontCrush > 0.5, "drum impact permanently crushes nose hood (was zero deformation), got ${drum.frontCrush}")
        assertTrue(drum.propBroken, "drum ruptures/breaks on 72 km/h direct ram")
        assertTrue(drum.speedDropVsControl > 60.0, "drum impact transfers real impulse to car")
    }

    @Test
    fun `tire stack cushions impact more than steel appliances or barrels`() {
        val tires = runInto("TIRES", 1000.0)
        val fridge = runInto("FRIDGE", 1000.0)
        val drum = runInto("DRUM", 1000.0)
        assertTrue(tires.carLoss > 0.0 && tires.carLoss < fridge.carLoss,
            "rubber tire stack damage (${tires.carLoss}) is small and below steel fridge (${fridge.carLoss})")
        assertTrue(fridge.carLoss < drum.carLoss,
            "steel fridge (${fridge.carLoss}) below heavy drum (${drum.carLoss})")
    }

    @Test
    fun `concrete jersey barrier deals heavier load than dumpster and scales with speed`() {
        val jerseySlow = runInto("JERSEY", 500.0)
        val jerseyFast = runInto("JERSEY", 1000.0)
        val dumpsterFast = runInto("DUMPSTER", 1000.0)
        assertTrue(jerseyFast.carLoss in 8.0..22.0, "jersey concrete hit at 1000 deals ~13 HP, got ${jerseyFast.carLoss}")
        assertTrue(jerseyFast.carLoss > jerseySlow.carLoss + 5.0,
            "jersey damage grows with impact speed: ${jerseyFast.carLoss} vs ${jerseySlow.carLoss}")
        assertTrue(jerseyFast.carLoss > dumpsterFast.carLoss,
            "solid concrete barrier hits harder than movable dumpster (${jerseyFast.carLoss} vs ${dumpsterFast.carLoss})")
        assertTrue(!jerseyFast.propBroken, "concrete jersey barrier survives one car ram")
        assertTrue(jerseyFast.speedDropVsControl > 250.0, "concrete barrier strongly arrests car momentum")
    }

    @Test
    fun `non-heavy structural prop hit only applies in PLAYING state`() {
        val paused = runInto("DRUM", 1000.0, ticks = 12, state = IronYardSimulation.State.PAUSED)
        // In PAUSED solve() does not call props.step at all; also verify direct props.step gating:
        val sim = IronYardSimulation(11L)
        sim.reset(false, false)
        sim.setState(IronYardSimulation.State.PAUSED)
        val p = sim.cars[sim.sel]
        for (q in sim.cars) q.active = false
        p.active = true
        p.x = 0.0; p.z = 0.0; p.yaw = 0.0; p.vx = 0.0; p.vz = 0.0; p.hp = 100.0
        val body = sim.props.live.first { it.ownerProp?.type == "DRUM" }
        body.C[0] = 0.0; body.C[2] = p.l + body.r - 4.0; body.V[2] = -900.0
        // Body moving into stationary car from front: vn = (0 - (-900))*1 > 0, b.m=0.11 non-heavy.
        sim.props.step(1.0 / 120.0, listOf(p))
        assertEquals(0.0, 100.0 - p.hp, 1e-9, "non-heavy prop does not apply crash hit outside PLAYING")
    }
}
