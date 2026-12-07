package org.oncraft.social.engine

import kotlin.random.Random
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WitnessResolverTest {

    @Test
    fun empty_candidates_returns_empty() {
        val w = WitnessResolver.resolve(
            emptyList(), "actor", Random(1), 0.5
        )
        assertTrue(w.isEmpty())
    }

    @Test
    fun probability_zero_returns_empty() {
        val w = WitnessResolver.resolve(
            listOf("a", "b", "c"), "actor", Random(1), 0.0
        )
        assertTrue(w.isEmpty())
    }

    @Test
    fun probability_one_returns_all_except_actor() {
        val w = WitnessResolver.resolve(
            listOf("a", "b", "actor", "c"), "actor", Random(1), 1.0
        )
        assertEquals(listOf("a", "b", "c"), w)
    }

    @Test
    fun actor_excluded_from_witnesses() {
        val w = WitnessResolver.resolve(
            listOf("actor"), "actor", Random(1), 1.0
        )
        assertTrue(w.isEmpty())
    }

    @Test
    fun probability_half_approximately_half_witnesses() {
        val candidates = (1..100).map { "p$it" }
        val w = WitnessResolver.resolve(candidates, "actor", Random(42), 0.5)
        // Статистически 50 из 100. Допускаем ±15 (биномиальное отклонение)
        assertTrue(w.size in 35..65, "got ${w.size} witnesses, expected ~50")
    }

    @Test
    fun deterministic_with_same_seed() {
        val candidates = (1..20).map { "p$it" }
        val w1 = WitnessResolver.resolve(candidates, "actor", Random(99), 0.5)
        val w2 = WitnessResolver.resolve(candidates, "actor", Random(99), 0.5)
        assertEquals(w1, w2)
    }

    @Test
    fun order_preserved() {
        val candidates = listOf("z", "a", "m", "b")
        val w = WitnessResolver.resolve(candidates, "actor", Random(1), 1.0)
        assertEquals(candidates, w)
    }

    @Test
    fun three_bots_probability_half_meets_threshold_about_half() {
        // По промпту: 3 бота, p=0.5 → P(>=2 из 3) = 0.5
        // Это ключевая проверка баланса: caught ~50% случаев
        val candidates = listOf("bot_1", "bot_2", "bot_3")
        var caught = 0
        val trials = 1000
        val rng = Random(7)
        repeat(trials) {
            val w = WitnessResolver.resolve(candidates, "player", rng, 0.5)
            if (w.size >= 2) caught++
        }
        val ratio = caught.toDouble() / trials
        // Ожидаем 0.5, допускаем ±0.05 (1000 trials, стд.откл ~0.016)
        assertTrue(
            ratio in 0.45..0.55,
            "caught ratio=$ratio, expected ~0.5 (P(>=2 из 3) при p=0.5)"
        )
    }
}
