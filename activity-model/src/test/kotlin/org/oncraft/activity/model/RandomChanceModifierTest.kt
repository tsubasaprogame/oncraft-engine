package org.oncraft.activity.model

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * ACTIVITY Фаза 5, пункт 15: модификатор шанса от стата.
 *
 * Без него `RandomChance` умеет только «50% всегда», а в SR2 шанс зависит
 * от выбора игрока: обгон на лучшей машине должен проходить чаще.
 *
 * ## Главное — кламп
 *
 * Без ограничения 0..100 десять пунктов стата при `perPoint = 15` дают 150%,
 * и условие становится «всегда истинно» там, где автор задумывал
 * рискованный бросок. Это тот же класс, что `BURNOUT_CAP`: число,
 * влияющее на исход, выходит за объявленную шкалу.
 */
class RandomChanceModifierTest {

    private fun ctx(vararg stats: Pair<String, Int>) =
        FinaleConditionContext(questStats = stats.toMap(), questId = "q", seed = 7L)

    // ── 1. Расчёт шанса ──────────────────────────────────────────────────

    @Test
    fun `without modifier the chance is unchanged`() {
        val c = FinaleCondition.RandomChance(chance = 40)
        assertEquals(40, c.chanceFor(emptyMap()))
        assertEquals(40, c.chanceFor(mapOf("speed" to 99)))
    }

    @Test
    fun `modifier raises the chance per stat point`() {
        val c = FinaleCondition.RandomChance(
            chance = 50,
            modifierStat = "car_speed",
            modifierPerPoint = 2,
        )
        assertEquals(50, c.chanceFor(mapOf("car_speed" to 0)))
        assertEquals(56, c.chanceFor(mapOf("car_speed" to 3)))
        assertEquals(70, c.chanceFor(mapOf("car_speed" to 10)))
    }

    @Test
    fun `negative modifier lowers the chance`() {
        val c = FinaleCondition.RandomChance(
            chance = 60,
            modifierStat = "damage",
            modifierPerPoint = -5,
        )
        assertEquals(60, c.chanceFor(mapOf("damage" to 0)))
        assertEquals(45, c.chanceFor(mapOf("damage" to 3)))
    }

    @Test
    fun `missing stat counts as zero`() {
        val c = FinaleCondition.RandomChance(
            chance = 30,
            modifierStat = "nonexistent",
            modifierPerPoint = 10,
        )
        assertEquals(30, c.chanceFor(emptyMap()))
    }

    // ── 2. Кламп ─────────────────────────────────────────────────────────

    @Test
    fun `chance never exceeds 100`() {
        val c = FinaleCondition.RandomChance(
            chance = 50,
            modifierStat = "speed",
            modifierPerPoint = 15,
        )
        assertEquals(100, c.chanceFor(mapOf("speed" to 10)), "150% должно срезаться до 100")
    }

    @Test
    fun `chance never goes below zero`() {
        val c = FinaleCondition.RandomChance(
            chance = 20,
            modifierStat = "penalty",
            modifierPerPoint = -15,
        )
        assertEquals(0, c.chanceFor(mapOf("penalty" to 10)), "-130% должно подняться до 0")
    }

    // ── 3. Влияние на результат условия ──────────────────────────────────

    @Test
    fun `zero effective chance is always false`() {
        val c = FinaleCondition.RandomChance(
            chance = 10,
            modifierStat = "penalty",
            modifierPerPoint = -20,
        )
        assertFalse(evaluateFinaleCondition(c, ctx("penalty" to 5)))
    }

    @Test
    fun `hundred effective chance is always true`() {
        val c = FinaleCondition.RandomChance(
            chance = 90,
            modifierStat = "speed",
            modifierPerPoint = 20,
        )
        assertTrue(evaluateFinaleCondition(c, ctx("speed" to 5)))
    }

    @Test
    fun `higher stat yields at least as many successes`() {
        // Статистическая проверка: больше стата — не меньше успехов.
        // Сравниваем доли на 200 разных seed'ах, чтобы не зависеть от одного.
        fun successes(statValue: Int): Int {
            val c = FinaleCondition.RandomChance(
                chance = 30,
                modifierStat = "speed",
                modifierPerPoint = 5,
            )
            return (1..200).count { s ->
                evaluateFinaleCondition(
                    c,
                    FinaleConditionContext(
                        questStats = mapOf("speed" to statValue),
                        questId = "q",
                        currentStepId = "step$s",
                        seed = s.toLong(),
                    ),
                )
            }
        }

        val low = successes(0)
        val high = successes(10)

        assertTrue(high >= low, "Высокий стат не должен давать меньше успехов: $low → $high")
        assertTrue(high > low, "Разница должна быть заметна: $low → $high")
    }

    @Test
    fun `roll stays deterministic for the same context`() {
        val c = FinaleCondition.RandomChance(chance = 50)
        val context = ctx("speed" to 5)
        assertEquals(
            evaluateFinaleCondition(c, context),
            evaluateFinaleCondition(c, context),
        )
    }

    // ── 4. Совместимость ─────────────────────────────────────────────────

    @Test
    fun `old json without modifier fields still works`() {
        val c = FinaleCondition.RandomChance(chance = 25)
        assertEquals(25, c.chanceFor(emptyMap()))
        assertEquals(null, c.modifierStat)
        assertEquals(0, c.modifierPerPoint)
    }
}
