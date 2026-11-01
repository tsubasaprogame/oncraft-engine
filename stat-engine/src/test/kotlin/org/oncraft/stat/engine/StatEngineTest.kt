package org.oncraft.stat.engine

import kotlin.random.Random
import org.junit.jupiter.api.Test
import org.oncraft.stat.model.ResourceSchema
import org.oncraft.stat.model.ResourceSpec
import org.oncraft.stat.model.RollOutcome
import org.oncraft.stat.model.StatConfig
import org.oncraft.stat.model.StatDelta
import org.oncraft.stat.model.StatId
import org.oncraft.stat.model.StatKind
import org.oncraft.stat.model.StatParameterSpec
import org.oncraft.stat.model.StatRollSpec
import org.oncraft.stat.model.StatSchema
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class StatEngineTest {

    // ── fixtures ──

    private fun param(
        id: String,
        order: Int,
        start: Int = 15,
        visibleFromDay: Int = 1
    ) = StatParameterSpec(
        id = StatId(id),
        name = id,
        icon = "?",
        displayOrder = order,
        start = start,
        visibleFromDay = visibleFromDay
    )

    private fun schema(
        parameters: List<StatParameterSpec> = listOf(
            param("stability", 1),
            param("speed", 2),
            param("compat", 3)
        ),
        active: Set<StatId> = setOf(
            StatId.STABILITY, StatId.SPEED, StatId.COMPAT
        ),
        teamThresholds: Map<Int, Int> = mapOf(1 to 240, 2 to 440)
    ) = StatSchema(
        parameters = parameters,
        active = active,
        defaultThreshold = 50,
        defaultPersonalFailBelow = 25,
        skewedMin = 25,
        skewedMax = 49,
        teamThresholds = teamThresholds
    )

    private fun resources(
        resources: List<ResourceSpec> = listOf(
            ResourceSpec(
                id = StatId.ENERGY, name = "E", icon = "E",
                kind = StatKind.RESOURCE, displayOrder = 1,
                start = 100, max = 100, min = 0
            ),
            ResourceSpec(
                id = StatId.BURNOUT, name = "F", icon = "F",
                kind = StatKind.RESOURCE, displayOrder = 2,
                start = 0, max = 100, min = 0
            ),
            ResourceSpec(
                id = StatId.BID, name = "B", icon = "B",
                kind = StatKind.MODIFIER, displayOrder = 3,
                start = 20
            )
        )
    ) = ResourceSchema(resources)

    private fun config(
        schema: StatSchema = schema(),
        resources: ResourceSchema = resources(),
        roll: StatRollSpec = StatRollSpec()
    ) = StatConfig(schema, resources, roll)

    // ── roll / resolveRoll ──

    @Test
    fun roll_seeded_is_deterministic() {
        val rng1 = Random(42)
        val rng2 = Random(42)
        repeat(20) {
            val a = StatEngine.roll(StatId.STABILITY, StatRollSpec(), rng1)
            val b = StatEngine.roll(StatId.STABILITY, StatRollSpec(), rng2)
            assertEquals(a.raw, b.raw)
            assertEquals(a.total, b.total)
            assertEquals(a.outcome, b.outcome)
        }
    }

    @Test
    fun roll_seeded_within_die_bounds() {
        val rng = Random(1)
        val spec = StatRollSpec()
        repeat(200) {
            val r = StatEngine.roll(StatId.STABILITY, spec, rng)
            assertTrue(r.raw in 1..spec.dieSize, "raw=${r.raw} out of 1..${spec.dieSize}")
        }
    }

    @Test
    fun resolve_roll_fail_on_low_raw() {
        val spec = StatRollSpec()
        val r1 = StatEngine.resolveRoll(StatId.STABILITY, 1, spec)
        assertEquals(RollOutcome.FAIL, r1.outcome)
        assertEquals(spec.failPenalty, r1.total)

        val r2 = StatEngine.resolveRoll(StatId.STABILITY, 2, spec)
        assertEquals(RollOutcome.FAIL, r2.outcome)
    }

    @Test
    fun resolve_roll_crit_on_high_raw() {
        val spec = StatRollSpec()
        val r19 = StatEngine.resolveRoll(StatId.STABILITY, 19, spec)
        assertEquals(RollOutcome.CRIT, r19.outcome)
        assertEquals(spec.critBonus, r19.total)

        val r20 = StatEngine.resolveRoll(StatId.STABILITY, 20, spec)
        assertEquals(RollOutcome.CRIT, r20.outcome)
        assertEquals(spec.critBonus, r20.total)
    }

    @Test
    fun resolve_roll_success_bounds_are_min_and_max_bonus() {
        val spec = StatRollSpec()      // min=8, max=18, critMin=19, failMax=2
        // первый успешный raw
        val low = StatEngine.resolveRoll(StatId.STABILITY, spec.failMax + 1, spec)
        assertEquals(RollOutcome.SUCCESS, low.outcome)
        assertEquals(spec.minBonus, low.total)

        // последний успешный raw (critMin - 1)
        val high = StatEngine.resolveRoll(StatId.STABILITY, spec.critMin - 1, spec)
        assertEquals(RollOutcome.SUCCESS, high.outcome)
        assertEquals(spec.maxBonus, high.total)
    }

    @Test
    fun resolve_roll_clamps_out_of_range_raw() {
        val spec = StatRollSpec()
        // raw=0 → clamp к 1 → FAIL
        val zero = StatEngine.resolveRoll(StatId.STABILITY, 0, spec)
        assertEquals(1, zero.raw)
        assertEquals(RollOutcome.FAIL, zero.outcome)

        // raw=99 → clamp к dieSize → CRIT
        val big = StatEngine.resolveRoll(StatId.STABILITY, 99, spec)
        assertEquals(spec.dieSize, big.raw)
        assertEquals(RollOutcome.CRIT, big.outcome)
    }

    // ── applyDelta / applyDeltas ──

    @Test
    fun apply_delta_to_parameter_is_unbounded() {
        val cfg = config()
        val state = mapOf<StatId, Int>(StatId.STABILITY to 15)

        val after = StatEngine.applyDelta(
            state, StatDelta(StatId.STABILITY, 100), cfg
        )
        assertEquals(115, after[StatId.STABILITY])
    }

    @Test
    fun apply_delta_to_resource_clamps_to_max() {
        val cfg = config()
        val state = mapOf<StatId, Int>(StatId.ENERGY to 90)

        val after = StatEngine.applyDelta(
            state, StatDelta(StatId.ENERGY, 30), cfg
        )
        assertEquals(100, after[StatId.ENERGY])
    }

    @Test
    fun apply_delta_to_resource_clamps_to_min() {
        val cfg = config()
        val state = mapOf<StatId, Int>(StatId.ENERGY to 10)

        val after = StatEngine.applyDelta(
            state, StatDelta(StatId.ENERGY, -50), cfg
        )
        assertEquals(0, after[StatId.ENERGY])
    }

    @Test
    fun apply_delta_uses_start_if_absent_in_state() {
        val cfg = config()
        val state = emptyMap<StatId, Int>()

        val after = StatEngine.applyDelta(
            state, StatDelta(StatId.ENERGY, -15), cfg
        )
        assertEquals(85, after[StatId.ENERGY])  // 100 (start) - 15
    }

    @Test
    fun apply_delta_ignores_unknown_id() {
        val cfg = config()
        val state = mapOf<StatId, Int>(StatId.STABILITY to 15)

        val after = StatEngine.applyDelta(
            state, StatDelta(StatId("ghost"), 10), cfg
        )
        assertEquals(state, after)
    }

    @Test
    fun apply_deltas_folds_sequentially() {
        val cfg = config()
        val state = mapOf<StatId, Int>(
            StatId.ENERGY to 100,
            StatId.STABILITY to 10
        )

        val after = StatEngine.applyDeltas(
            state,
            listOf(
                StatDelta(StatId.ENERGY, -15),
                StatDelta(StatId.STABILITY, 5),
                StatDelta(StatId.ENERGY, -10)
            ),
            cfg
        )
        assertEquals(75, after[StatId.ENERGY])
        assertEquals(15, after[StatId.STABILITY])
    }

    // ── aggregate ──

    @Test
    fun aggregate_sums_active_parameters_only() {
        val cfg = config()
        val state = mapOf<StatId, Int>(
            StatId.STABILITY to 50,
            StatId.SPEED to 60,
            StatId.COMPAT to 40,
            StatId.ENERGY to 100,       // не участвует
            StatId.BID to 20            // не участвует
        )
        assertEquals(150, StatEngine.aggregate(state, cfg))
    }

    @Test
    fun aggregate_uses_start_for_missing_parameter() {
        val cfg = config()
        val state = mapOf<StatId, Int>(StatId.STABILITY to 50)
        // speed=15, compat=15 (start), stability=50 → 80
        assertEquals(80, StatEngine.aggregate(state, cfg))
    }

    @Test
    fun aggregate_team_sums_all_players() {
        val cfg = config()
        val p1 = mapOf<StatId, Int>(
            StatId.STABILITY to 30, StatId.SPEED to 30, StatId.COMPAT to 30
        )
        val p2 = mapOf<StatId, Int>(
            StatId.STABILITY to 40, StatId.SPEED to 40, StatId.COMPAT to 40
        )
        assertEquals(90, StatEngine.aggregate(p1, cfg))
        assertEquals(120, StatEngine.aggregate(p2, cfg))
        assertEquals(210, StatEngine.aggregateTeam(listOf(p1, p2), cfg))
    }

    // ── personalFailures ──

    @Test
    fun personal_failures_flags_parameters_below_threshold() {
        val cfg = config()
        val state = mapOf<StatId, Int>(
            StatId.STABILITY to 10,      // < 25 → fail
            StatId.SPEED to 30,          // ok
            StatId.COMPAT to 5           // < 25 → fail
        )
        val failed = StatEngine.personalFailures(state, cfg)
        assertEquals(setOf(StatId.STABILITY, StatId.COMPAT), failed.toSet())
    }

    @Test
    fun personal_failures_empty_when_all_above_threshold() {
        val cfg = config()
        val state = mapOf<StatId, Int>(
            StatId.STABILITY to 30,
            StatId.SPEED to 30,
            StatId.COMPAT to 30
        )
        assertTrue(StatEngine.personalFailures(state, cfg).isEmpty())
    }
}
