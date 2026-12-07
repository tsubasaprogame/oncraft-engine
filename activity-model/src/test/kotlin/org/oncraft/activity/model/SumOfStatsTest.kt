package org.oncraft.activity.model

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * ACTIVITY Фаза 5: `SumOfStats` — сумма нескольких статов в диапазоне.
 *
 * Нужен менеджмент-квестам, где распределяются ограниченные ресурсы:
 * «Таксист» — 104 страницы по 6 рубрикам, «Лыжный курорт» — бюджет.
 *
 * `StatBetween` этого не умеет: он про один стат, и «каждая рубрика от 0
 * до 104» — не то же самое, что «всего ровно 104»: можно раздуть одну
 * рубрику и обнулить остальные.
 */
class SumOfStatsTest {

    private val pages = listOf("news", "hardware", "reviews", "offgames", "gamebuild", "humor")

    private fun ctx(vararg pairs: Pair<String, Int>) =
        FinaleConditionContext(questStats = pairs.toMap())

    @Test
    fun `sum inside range is true`() {
        val c = FinaleCondition.SumOfStats(pages, min = 104, max = 104)
        val context = ctx(
            "news" to 20, "hardware" to 20, "reviews" to 20,
            "offgames" to 20, "gamebuild" to 20, "humor" to 4,
        )
        assertTrue(evaluateFinaleCondition(c, context))
    }

    @Test
    fun `sum below range is false`() {
        val c = FinaleCondition.SumOfStats(pages, min = 104, max = 104)
        val context = ctx("news" to 100)
        assertFalse(evaluateFinaleCondition(c, context))
    }

    @Test
    fun `sum above range is false`() {
        val c = FinaleCondition.SumOfStats(pages, min = 104, max = 104)
        val context = ctx("news" to 200)
        assertFalse(evaluateFinaleCondition(c, context))
    }

    @Test
    fun `unbalanced distribution with the same total still passes`() {
        // Условие про СУММУ, а не про баланс: если автор хочет баланс,
        // он комбинирует SumOfStats с StatBetween на каждой рубрике.
        val c = FinaleCondition.SumOfStats(pages, min = 104, max = 104)
        val context = ctx("news" to 104)
        assertTrue(evaluateFinaleCondition(c, context))
    }

    @Test
    fun `missing stats count as zero`() {
        val c = FinaleCondition.SumOfStats(pages, min = 10, max = 10)
        val context = ctx("news" to 10)
        assertTrue(evaluateFinaleCondition(c, context))
    }

    @Test
    fun `range bounds are inclusive`() {
        val c = FinaleCondition.SumOfStats(listOf("a", "b"), min = 5, max = 7)
        assertFalse(evaluateFinaleCondition(c, ctx("a" to 4, "b" to 0)))
        assertTrue(evaluateFinaleCondition(c, ctx("a" to 5, "b" to 0)))
        assertTrue(evaluateFinaleCondition(c, ctx("a" to 7, "b" to 0)))
        assertFalse(evaluateFinaleCondition(c, ctx("a" to 8, "b" to 0)))
    }

    @Test
    fun `empty stats list is an error and never passes`() {
        // Пустой список ничего не проверяет — молча давать true нельзя:
        // валидатор должен ловить такое, а не игрок в рантайме.
        val c = FinaleCondition.SumOfStats(emptyList(), min = 0, max = 0)
        assertFalse(evaluateFinaleCondition(c, ctx()))
        assertFalse(evaluateFinaleCondition(c, ctx("a" to 0)))
    }

    @Test
    fun `composes with And for balance plus total`() {
        // Типичный авторский запрос: «всего 104 И ни одна рубрика не больше 40».
        val c = FinaleCondition.And(
            all = listOf(
                FinaleCondition.SumOfStats(pages, min = 104, max = 104),
                FinaleCondition.StatBetween("news", 0, 40),
            ),
        )
        assertTrue(evaluateFinaleCondition(c, ctx("news" to 40, "hardware" to 64)))
        assertFalse(evaluateFinaleCondition(c, ctx("news" to 104)), "Перекос по рубрике news")
    }
}
