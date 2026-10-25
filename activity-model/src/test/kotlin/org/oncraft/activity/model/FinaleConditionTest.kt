package org.oncraft.activity.model

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * ACTIVITY Фаза 3: юнит-тесты исполняемых условий финала.
 *
 * Каждый из 11 типов [FinaleCondition] проверяется отдельно: истинно,
 * ложно и граничный случай. Плюс детерминизм `RandomChance` — без него
 * реплей (TD-230) разошёлся бы.
 */
class FinaleConditionTest {

    private fun ctx(
        stats: Map<String, Int> = emptyMap(),
        flags: Set<String> = emptySet(),
        teamSum: Int = 0,
        teamThreshold: Int = 400,
        step: String = "d4_assembly",
        seed: Long = 42L,
    ) = FinaleConditionContext(
        questStats = stats,
        playerFlags = flags,
        teamSum = teamSum,
        teamThreshold = teamThreshold,
        currentStepId = step,
        questId = "corelib",
        day = 4,
        seed = seed,
    )

    // --- FlagSet / FlagNotSet ---

    @Test
    fun `FlagSet true when flag present`() {
        val c = FinaleCondition.FlagSet("stole_something")
        assertTrue(evaluateFinaleCondition(c, ctx(flags = setOf("stole_something"))))
        assertFalse(evaluateFinaleCondition(c, ctx(flags = setOf("lied_something"))))
    }

    @Test
    fun `FlagNotSet true when flag absent`() {
        val c = FinaleCondition.FlagNotSet("caught_lying")
        assertTrue(evaluateFinaleCondition(c, ctx(flags = emptySet())))
        assertFalse(evaluateFinaleCondition(c, ctx(flags = setOf("caught_lying"))))
    }

    // --- Stat-сравнения ---

    @Test
    fun `StatAbove is strictly greater`() {
        val c = FinaleCondition.StatAbove("burnout", 100)
        assertTrue(evaluateFinaleCondition(c, ctx(stats = mapOf("burnout" to 101))))
        assertFalse(evaluateFinaleCondition(c, ctx(stats = mapOf("burnout" to 100))), "равно — не больше")
        assertFalse(evaluateFinaleCondition(c, ctx(stats = mapOf("burnout" to 99))))
    }

    @Test
    fun `StatBelow is strictly less`() {
        val c = FinaleCondition.StatBelow("stability", 25)
        assertTrue(evaluateFinaleCondition(c, ctx(stats = mapOf("stability" to 24))))
        assertFalse(evaluateFinaleCondition(c, ctx(stats = mapOf("stability" to 25))), "равно — не меньше")
        assertFalse(evaluateFinaleCondition(c, ctx(stats = mapOf("stability" to 26))))
    }

    @Test
    fun `StatBetween is inclusive on both ends`() {
        val c = FinaleCondition.StatBetween("burnout", 75, 100)
        assertTrue(evaluateFinaleCondition(c, ctx(stats = mapOf("burnout" to 75))), "нижняя граница включена")
        assertTrue(evaluateFinaleCondition(c, ctx(stats = mapOf("burnout" to 100))), "верхняя граница включена")
        assertTrue(evaluateFinaleCondition(c, ctx(stats = mapOf("burnout" to 88))))
        assertFalse(evaluateFinaleCondition(c, ctx(stats = mapOf("burnout" to 74))))
        assertFalse(evaluateFinaleCondition(c, ctx(stats = mapOf("burnout" to 101))))
    }

    @Test
    fun `missing stat is treated as zero`() {
        // Старый резолвер тоже брал ?: 0 — поведение сохранено.
        assertFalse(evaluateFinaleCondition(FinaleCondition.StatAbove("burnout", 0), ctx()))
        assertTrue(evaluateFinaleCondition(FinaleCondition.StatBelow("burnout", 1), ctx()))
    }

    // --- Team sum ---

    @Test
    fun `TeamSumAtLeast uses context threshold when not overridden`() {
        val c = FinaleCondition.TeamSumAtLeast()
        assertTrue(evaluateFinaleCondition(c, ctx(teamSum = 400, teamThreshold = 400)))
        assertFalse(evaluateFinaleCondition(c, ctx(teamSum = 399, teamThreshold = 400)))
    }

    @Test
    fun `TeamSumAtLeast honors explicit threshold`() {
        val c = FinaleCondition.TeamSumAtLeast(threshold = 200)
        assertTrue(evaluateFinaleCondition(c, ctx(teamSum = 250, teamThreshold = 400)))
        assertFalse(evaluateFinaleCondition(c, ctx(teamSum = 150, teamThreshold = 400)))
    }

    @Test
    fun `TeamSumAtLeastOffset subtracts offset from threshold`() {
        val c = FinaleCondition.TeamSumAtLeastOffset(offset = 50)
        assertTrue(evaluateFinaleCondition(c, ctx(teamSum = 350, teamThreshold = 400)))
        assertFalse(evaluateFinaleCondition(c, ctx(teamSum = 349, teamThreshold = 400)))
    }

    // --- Логические ---

    @Test
    fun `And requires all, empty And is true`() {
        val t = FinaleCondition.StatAbove("a", 0)
        val f = FinaleCondition.StatAbove("a", 100)
        assertTrue(evaluateFinaleCondition(FinaleCondition.And(listOf(t, t)), ctx(stats = mapOf("a" to 5))))
        assertFalse(evaluateFinaleCondition(FinaleCondition.And(listOf(t, f)), ctx(stats = mapOf("a" to 5))))
        assertTrue(evaluateFinaleCondition(FinaleCondition.And(emptyList()), ctx()), "пустой And = нейтральный true")
    }

    @Test
    fun `Or requires any, empty Or is false`() {
        val t = FinaleCondition.StatAbove("a", 0)
        val f = FinaleCondition.StatAbove("a", 100)
        assertTrue(evaluateFinaleCondition(FinaleCondition.Or(listOf(f, t)), ctx(stats = mapOf("a" to 5))))
        assertFalse(evaluateFinaleCondition(FinaleCondition.Or(listOf(f, f)), ctx(stats = mapOf("a" to 5))))
        assertFalse(evaluateFinaleCondition(FinaleCondition.Or(emptyList()), ctx()), "пустой Or = false")
    }

    @Test
    fun `Not inverts`() {
        val t = FinaleCondition.StatAbove("a", 0)
        assertFalse(evaluateFinaleCondition(FinaleCondition.Not(t), ctx(stats = mapOf("a" to 5))))
        assertTrue(evaluateFinaleCondition(FinaleCondition.Not(t), ctx(stats = mapOf("a" to -1))))
    }

    // --- RandomChance: детерминизм ---

    @Test
    fun `RandomChance is deterministic for same context`() {
        val c = FinaleCondition.RandomChance(chance = 50, rollId = "finale")
        val first = evaluateFinaleCondition(c, ctx(seed = 42L))
        repeat(20) {
            assertEquals(first, evaluateFinaleCondition(c, ctx(seed = 42L)), "один seed → один результат")
        }
    }

    @Test
    fun `RandomChance zero is never, hundred is always`() {
        assertFalse(evaluateFinaleCondition(FinaleCondition.RandomChance(0), ctx()))
        assertTrue(evaluateFinaleCondition(FinaleCondition.RandomChance(100), ctx()))
    }

    @Test
    fun `RandomChance differs by rollId`() {
        // Разные rollId должны давать независимые роллы, иначе два
        // RandomChance в одном финале коррелировали бы.
        val rolls = (1..20).map { i ->
            ctx(seed = i.toLong()).roll("alpha") to ctx(seed = i.toLong()).roll("beta")
        }
        assertTrue(rolls.any { it.first != it.second }, "роллы по разным id не должны быть идентичны")
    }

    @Test
    fun `RandomChance differs by seed`() {
        val a = (1..30).map { FinaleConditionContext(questId = "q", seed = it.toLong()).roll("r") }
        assertTrue(a.distinct().size > 1, "разные seed дают разные роллы")
    }

    // --- Заглушки до фазы 4a ---

    @Test
    fun `StepVisited is false without provider`() {
        assertFalse(evaluateFinaleCondition(FinaleCondition.StepVisited("d2_repair"), ctx()))
    }

    @Test
    fun `StepVisited uses provider when given`() {
        val withProvider = ctx().copy(visitedStepsProvider = { it == "d2_repair" })
        assertTrue(evaluateFinaleCondition(FinaleCondition.StepVisited("d2_repair"), withProvider))
        assertFalse(evaluateFinaleCondition(FinaleCondition.StepVisited("d3_work"), withProvider))
    }

    @Test
    fun `ItemHeld is false without provider`() {
        // До фазы 4a (CHECK_ITEM) — честный false: лучше финал не сработает,
        // чем сработает по ложному «предмет есть».
        assertFalse(evaluateFinaleCondition(FinaleCondition.ItemHeld("parts"), ctx()))
    }

    @Test
    fun `ItemHeld uses provider when given`() {
        val withProvider = ctx().copy(itemHeldProvider = { id, _ -> id == "parts" })
        assertTrue(evaluateFinaleCondition(FinaleCondition.ItemHeld("parts"), withProvider))
        assertFalse(evaluateFinaleCondition(FinaleCondition.ItemHeld("engine"), withProvider))
    }

    // --- Порядок вычисления не влияет ---

    @Test
    fun `short-circuit does not change RandomChance result`() {
        // And с заведомо ложным первым элементом не должен вычислять
        // RandomChance — но если вычисляет, результат не должен меняться.
        val chance = FinaleCondition.RandomChance(50, "x")
        val c = FinaleCondition.And(listOf(FinaleCondition.StatAbove("a", 1000), chance))
        val viaAnd = evaluateFinaleCondition(c, ctx())
        val direct = evaluateFinaleCondition(chance, ctx())
        assertFalse(viaAnd)
        assertEquals(direct, evaluateFinaleCondition(chance, ctx()), "ролл не зависит от порядка")
    }
}
