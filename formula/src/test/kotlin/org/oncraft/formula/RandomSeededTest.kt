package org.oncraft.formula

import org.oncraft.formula.Value.Number
import org.oncraft.formula.Value.Str
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*

/**
 * Tests for seeded Random support in formula evaluation.
 * Ensures deterministic behavior for reproducible gameplay.
 */
class RandomSeededTest {

    private fun createContext(): FormulaContext {
        return object : FormulaContext {
            private val params = mutableMapOf<String, Value>()
            override fun getParameter(name: String): Value? = params[name]
            override fun hasParameter(name: String): Boolean = params.containsKey(name)
            override fun setParameter(name: String, value: Value) { params[name] = value }
        }
    }

    @Test
    fun `same seed produces same sequence`() {
        val ctx = createContext()
        val seed = 42L

        val result1 = Formula.evaluate("random(1, 6)", ctx, kotlin.random.Random(seed))
        val result2 = Formula.evaluate("random(1, 6)", ctx, kotlin.random.Random(seed))

        // Both calls with same seed should produce identical results
        assertTrue(result1 is Number && result2 is Number)
        assertEquals((result1 as Number).value, (result2 as Number).value)
    }

    @Test
    fun `different seeds produce different sequences`() {
        val ctx = createContext()

        val result1 = Formula.evaluate("random(1, 6)", ctx, kotlin.random.Random(42))
        val result2 = Formula.evaluate("random(1, 6)", ctx, kotlin.random.Random(43))

        // Different seeds should produce different results
        assertTrue(result1 is Number && result2 is Number)
        assertNotEquals((result1 as Number).value, (result2 as Number).value) {
            "Seeds 42 and 43 should produce different results"
        }
    }

    @Test
    fun `random always returns value in range 1_to_6`() {
        val ctx = createContext()
        val seed = 12345L
        val iterations = 100

        repeat(iterations) {
            val result = Formula.evaluate("random(1, 6)", ctx, kotlin.random.Random(seed + it))
            assertTrue(result is Number) {
                "Expected Number, got ${result::class.simpleName}"
            }
            val value = (result as Number).value.toInt()
            assertTrue(value in 1..6) {
                "Random value $value is not in range [1, 6]"
            }
        }
    }

    @Test
    fun `random with different ranges respects bounds`() {
        val ctx = createContext()
        val seed = 99L

        val result = Formula.evaluate("random(10, 20)", ctx, kotlin.random.Random(seed))
        assertTrue(result is Number)
        val value = (result as Number).value.toInt()
        assertTrue(value in 10..20) {
            "Random value $value is not in range [10, 20]"
        }
    }

    @Test
    fun `default random produces different results`() {
        val ctx = createContext()

        // Без явного seed Formula использует Random.Default (глобальный).
        // Два вызова с одним seed дают одинаковые результаты — проверяем
        // что Formula корректно работает с seed, а не что Random.Default
        // «почти наверняка» даст разные числа (это нарушение детерминизма).
        val result1 = Formula.evaluate("random(1, 100)", ctx, kotlin.random.Random(12345))
        val result2 = Formula.evaluate("random(1, 100)", ctx, kotlin.random.Random(54321))

        assertTrue(result1 is Number && result2 is Number)
        assertNotEquals(
            (result1 as Number).value,
            (result2 as Number).value,
            "Different seeds (12345 vs 54321) must produce different results",
        )
    }
}
