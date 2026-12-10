package org.oncraft.social.engine

import kotlin.random.Random
import org.junit.jupiter.api.Test
import org.oncraft.social.model.SocialEffect
import org.oncraft.social.model.SocialEffectTarget
import org.oncraft.stat.model.StatId
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SocialEngineTest {

    private val activeStats = listOf(
        StatId.STABILITY,
        StatId.SPEED,
        StatId.COMPAT
    )

    private fun fixedEffect(
        target: SocialEffectTarget = SocialEffectTarget.SELF,
        statId: StatId? = StatId.STABILITY,
        value: Int = 5
    ) = SocialEffect(target, statId, value, value)

    private fun rangedEffect(
        target: SocialEffectTarget = SocialEffectTarget.SELF,
        statId: StatId? = StatId.STABILITY,
        min: Int = -10,
        max: Int = 15
    ) = SocialEffect(target, statId, min, max)

    // ── fixed value ──

    @Test
    fun fixed_effect_returns_single_delta() {
        val deltas = SocialEngine.rollEffects(
            listOf(fixedEffect(value = 15)),
            SocialEffectTarget.SELF,
            activeStats,
            Random(42)
        )
        assertEquals(1, deltas.size)
        assertEquals(StatId.STABILITY, deltas[0].id)
        assertEquals(15, deltas[0].amount)
    }

    @Test
    fun fixed_effect_does_not_consume_rng() {
        val rng1 = Random(1)
        val rng2 = Random(1)
        // Оба вызова с фиксированным эффектом не тратят RNG
        SocialEngine.rollEffects(
            listOf(fixedEffect(value = 5)), SocialEffectTarget.SELF, activeStats, rng1
        )
        val next1 = rng1.nextInt(1000)
        val next2 = rng2.nextInt(1000)
        assertEquals(next1, next2)
    }

    // ── ranged value ──

    @Test
    fun ranged_effect_value_in_bounds() {
        val rng = Random(42)
        repeat(200) {
            val deltas = SocialEngine.rollEffects(
                listOf(rangedEffect(min = -10, max = 15)),
                SocialEffectTarget.SELF,
                activeStats,
                rng
            )
            val v = deltas[0].amount
            assertTrue(v in -10..15, "value=$v outside [-10, 15]")
        }
    }

    @Test
    fun ranged_effect_hits_both_bounds_over_many_rolls() {
        val rng = Random(7)
        var sawMin = false
        var sawMax = false
        repeat(500) {
            val v = SocialEngine.rollEffects(
                listOf(rangedEffect(min = -10, max = 15)),
                SocialEffectTarget.SELF,
                activeStats,
                rng
            )[0].amount
            if (v == -10) sawMin = true
            if (v == 15) sawMax = true
        }
        assertTrue(sawMin, "never hit min=-10 in 500 rolls")
        assertTrue(sawMax, "never hit max=15 in 500 rolls")
    }

    @Test
    fun ranged_effect_deterministic_with_same_seed() {
        val r1 = SocialEngine.rollEffects(
            listOf(rangedEffect()), SocialEffectTarget.SELF, activeStats, Random(99)
        )
        val r2 = SocialEngine.rollEffects(
            listOf(rangedEffect()), SocialEffectTarget.SELF, activeStats, Random(99)
        )
        assertEquals(r1[0].amount, r2[0].amount)
    }

    // ── target filter ──

    @Test
    fun effects_filtered_by_target() {
        val effects = listOf(
            fixedEffect(target = SocialEffectTarget.SELF, value = 5),
            fixedEffect(target = SocialEffectTarget.TARGET, value = 15)
        )
        val selfDeltas = SocialEngine.rollEffects(
            effects, SocialEffectTarget.SELF, activeStats, Random(1)
        )
        val targetDeltas = SocialEngine.rollEffects(
            effects, SocialEffectTarget.TARGET, activeStats, Random(1)
        )
        assertEquals(1, selfDeltas.size)
        assertEquals(5, selfDeltas[0].amount)
        assertEquals(1, targetDeltas.size)
        assertEquals(15, targetDeltas[0].amount)
    }

    @Test
    fun no_matching_target_returns_empty() {
        val effects = listOf(fixedEffect(target = SocialEffectTarget.SELF))
        val deltas = SocialEngine.rollEffects(
            effects, SocialEffectTarget.TARGET, activeStats, Random(1)
        )
        assertTrue(deltas.isEmpty())
    }

    // ── random stat selection ──

    @Test
    fun null_stat_id_picks_from_active_stats() {
        val rng = Random(42)
        val picked = mutableSetOf<StatId>()
        repeat(100) {
            val deltas = SocialEngine.rollEffects(
                listOf(rangedEffect(statId = null)),
                SocialEffectTarget.SELF,
                activeStats,
                rng
            )
            assertTrue(deltas[0].id in activeStats)
            picked += deltas[0].id
        }
        // За 100 бросков должны были выпасть все три параметра
        assertEquals(activeStats.toSet(), picked)
    }

    @Test
    fun null_stat_id_with_empty_active_stats_skips_effect() {
        val deltas = SocialEngine.rollEffects(
            listOf(rangedEffect(statId = null)),
            SocialEffectTarget.SELF,
            emptyList(),
            Random(1)
        )
        assertTrue(deltas.isEmpty())
    }

    // ── multiple effects ──

    @Test
    fun multiple_effects_produce_multiple_deltas() {
        val effects = listOf(
            fixedEffect(statId = StatId.STABILITY, value = 5),
            fixedEffect(statId = StatId.SPEED, value = 3),
            fixedEffect(statId = StatId.COMPAT, value = -2)
        )
        val deltas = SocialEngine.rollEffects(
            effects, SocialEffectTarget.SELF, activeStats, Random(1)
        )
        assertEquals(3, deltas.size)
        assertEquals(5, deltas.first { it.id == StatId.STABILITY }.amount)
        assertEquals(3, deltas.first { it.id == StatId.SPEED }.amount)
        assertEquals(-2, deltas.first { it.id == StatId.COMPAT }.amount)
    }

    @Test
    fun empty_effects_returns_empty() {
        val deltas = SocialEngine.rollEffects(
            emptyList(), SocialEffectTarget.SELF, activeStats, Random(1)
        )
        assertTrue(deltas.isEmpty())
    }
}
