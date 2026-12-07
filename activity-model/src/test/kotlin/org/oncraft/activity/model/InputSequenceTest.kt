package org.oncraft.activity.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * ACTIVITY Фаза 5, пункт 5: `INPUT_SEQUENCE` — ввод последовательности.
 *
 * Собрать её из четырёх отдельных `INPUT` можно (4 шага + 16 действий в JSON
 * на два эпизода «Эдельвейса»), но это раздувает контент и делает ошибку
 * в середине неотличимой от ошибки в конце.
 *
 * Главное свойство: **разделители эквивалентны**. Игрок не должен провалить
 * головоломку из-за того, что поставил запятую вместо пробела.
 */
class InputSequenceTest {

    private fun seq(length: Int) = InputSpec(stat = "code", sequenceLength = length)

    // ── 1. Канонизация ───────────────────────────────────────────────────

    @Test
    fun `sequenceLength makes the spec a sequence`() {
        assertTrue(seq(4).isSequence)
        assertFalse(InputSpec(stat = "x").isSequence)
    }

    @Test
    fun `all separator styles give the same canonical value`() {
        val spec = seq(4)
        val expected = "2-3-1-2"

        assertEquals(expected, spec.normalize("2-3-1-2"))
        assertEquals(expected, spec.normalize("2 3 1 2"))
        assertEquals(expected, spec.normalize("2,3,1,2"))
        assertEquals(expected, spec.normalize("2.3.1.2"))
        assertEquals(expected, spec.normalize("2 -> 3 -> 1 -> 2"))
        assertEquals(expected, spec.normalize("  2 , 3 , 1 , 2  "))
    }

    @Test
    fun `wrong length is rejected`() {
        val spec = seq(4)
        assertNull(spec.normalize("2-3-1"), "Три элемента вместо четырёх")
        assertNull(spec.normalize("2-3-1-2-1"), "Пять элементов вместо четырёх")
        assertNull(spec.normalize(""), "Пустой ввод")
        assertNull(spec.normalize("   "), "Только разделители")
    }

    @Test
    fun `elements are not restricted to digits`() {
        // Парк аттракционов: оранжевый → зелёный → голубой → синий.
        val spec = seq(4)
        assertEquals(
            "оранжевый-зелёный-голубой-синий",
            spec.normalize("оранжевый, зелёный, голубой, синий"),
        )
    }

    @Test
    fun `sequence takes priority over numeric`() {
        // numeric + sequenceLength одновременно: канонизируем как последовательность,
        // иначе каждый элемент пришлось бы превращать в Int и терять смысл.
        val spec = InputSpec(stat = "code", numeric = true, sequenceLength = 3)
        assertEquals("2-3-1", spec.normalize("2,3,1"))
        assertNull(spec.normalize("2,3"))
    }

    @Test
    fun `round trip through canonical form is stable`() {
        val spec = seq(4)
        val once = spec.normalize("2 3 1 2")!!
        val twice = spec.normalize(once)!!
        assertEquals(once, twice, "Повторная канонизация не должна менять значение")
    }

    // ── 2. Сравнение через StringEquals ──────────────────────────────────

    @Test
    fun `StringEquals matches the canonical sequence`() {
        val spec = seq(4)
        val expected = spec.normalize("2-3-1-2")!!
        val condition = FinaleCondition.StringEquals("code", expected)

        val ctx = FinaleConditionContext(stringStats = mapOf("code" to spec.normalize("2 3 1 2")!!))
        assertTrue(evaluateFinaleCondition(condition, ctx))

        val wrong = FinaleConditionContext(stringStats = mapOf("code" to spec.normalize("1 2 3 2")!!))
        assertFalse(evaluateFinaleCondition(condition, wrong))
    }

    @Test
    fun `order matters for sequences`() {
        val spec = seq(4)
        val a = spec.normalize("2-3-1-2")!!
        val b = spec.normalize("2-1-3-2")!!
        assertEquals(4, a.split("-").size)
        assertFalse(a == b, "Разный порядок — разная последовательность")
    }

    @Test
    fun `invalid sequence length is rejected`() {
        runCatching { InputSpec(stat = "x", sequenceLength = -1) }
            .also { assertTrue(it.isFailure, "Отрицательная длина недопустима") }
    }
}
