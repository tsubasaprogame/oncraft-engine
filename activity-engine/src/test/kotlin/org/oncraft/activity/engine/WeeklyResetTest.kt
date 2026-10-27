package org.oncraft.activity.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.activity.model.Action
import org.oncraft.activity.model.ActionType
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityKind
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.activity.model.ActivitySource
import org.oncraft.activity.model.ActivityState
import org.oncraft.activity.model.Condition
import org.oncraft.activity.model.ConditionType
import org.oncraft.activity.model.Step
import org.oncraft.event.model.TimeHourPassedEvent

/**
 * ACTIVITY Фаза 5: `weeklyReset` — сброс недельных статов на границе недели.
 *
 * Менеджмент-симы цикличны: «Таксист» — 104 страницы каждую неделю,
 * «Лыжный курорт» — бюджет на неделю. Собрать это из `SET_QUEST_STAT 0`
 * на каждом шаге значило бы 48 действий в JSON вместо шести имён.
 *
 * Главное свойство, которое легко сломать: сброс срабатывает **только**
 * на границе недели. Если он стирает накопленное на каждом дне, квест
 * становится непроходимым.
 */
class WeeklyResetTest {

    private fun registryOf(activity: Activity): ActivityRegistry =
        ActivityRegistry().also { it.register(activity) }

    private val tick get() = TimeHourPassedEvent("e", 0L, 1L, 1L)

    private fun activityOf(reset: List<String>, toDay: Int) = Activity(
        id = "q",
        kind = ActivityKind.STORY,
        title = "Q",
        steps = listOf(
            Step(
                id = "s1",
                condition = Condition(type = ConditionType.WAIT),
                onComplete = listOf(Action(type = ActionType.ADVANCE_DAY, toDay = toDay)),
                nextStepId = "after",
            ),
            Step(id = "after", condition = Condition(type = ConditionType.CHOICE)),
        ),
        source = ActivitySource.STATION,
        weeklyReset = reset,
    )

    private fun statsAfter(
        reset: List<String>,
        toDay: Int,
        preset: Map<String, Int> = emptyMap(),
    ): Map<String, Int> {
        val act = activityOf(reset, toDay)
        val engine = ActivityEngine(registryOf(act))
        val started = engine.start(act.id, ActivityState(), 1L)
        val active = started.active.getValue(act.id)
        val seeded = started.withActive(active.copy(questStats = active.questStats + preset))
        val result = engine.progress(tick, seeded, 2L, "p1")
        return result.newState.active.getValue(act.id).questStats
    }

    @Test
    fun `weekly stats are cleared on day 7`() {
        val stats = statsAfter(
            reset = listOf("news", "humor"),
            toDay = 7,
            preset = mapOf("news" to 30, "humor" to 12),
        )

        assertEquals(0, stats["news"], "На 7-й день недельные статы сбрасываются")
        assertEquals(0, stats["humor"])
    }

    @Test
    fun `weekly stats survive non-boundary days`() {
        val stats = statsAfter(reset = listOf("news"), toDay = 5, preset = mapOf("news" to 30))
        assertEquals(30, stats["news"], "День 5 — не граница недели")
    }

    @Test
    fun `weekly stats survive day 1`() {
        val stats = statsAfter(reset = listOf("news"), toDay = 1, preset = mapOf("news" to 30))
        assertEquals(30, stats["news"], "Стартовый день не сбрасывает накопленное")
    }

    @Test
    fun `weekly stats cleared again on day 14`() {
        val stats = statsAfter(reset = listOf("news"), toDay = 14, preset = mapOf("news" to 30))
        assertEquals(0, stats["news"], "Каждая неделя — новый цикл")
    }

    @Test
    fun `stats not listed are untouched`() {
        val stats = statsAfter(
            reset = listOf("news"),
            toDay = 7,
            preset = mapOf("news" to 30, "reputation" to 55),
        )

        assertEquals(0, stats["news"])
        assertEquals(55, stats["reputation"], "Сброс не трогает остальное")
    }

    @Test
    fun `system stats are never reset`() {
        // Обнуление current_day откатило бы календарь квеста,
        // и ADVANCE_DAY начал бы считать день заново.
        val stats = statsAfter(
            reset = listOf("current_day", "night_simulated_day"),
            toDay = 7,
            preset = mapOf("news" to 1),
        )

        assertEquals(7, stats["current_day"], "День не сбрасывается никогда")
    }

    @Test
    fun `empty reset list changes nothing`() {
        val stats = statsAfter(reset = emptyList(), toDay = 7, preset = mapOf("news" to 30))
        assertEquals(30, stats["news"], "Без объявленного reset ничего не сбрасывается")
    }

    @Test
    fun `repeated advance on the same day does not reset twice`() {
        val act = activityOf(listOf("news"), toDay = 7)
        val engine = ActivityEngine(registryOf(act))
        var state = engine.start(act.id, ActivityState(), 1L)
        val seeded = state.active.getValue(act.id)
        state = state.withActive(seeded.copy(questStats = seeded.questStats + ("news" to 30)))

        state = engine.progress(tick, state, 2L, "p1").newState
        assertEquals(0, state.active.getValue(act.id).questStats["news"])

        // Накопили заново в тот же день — повторный проход не должен
        // снова обнулять: день тот же, границы недели не было.
        val again = state.active.getValue(act.id)
        state = state.withActive(again.copy(questStats = again.questStats + ("news" to 15)))
        state = engine.progress(tick, state, 3L, "p1").newState

        assertEquals(
            15,
            state.active.getValue(act.id).questStats["news"],
            "Повторный проход в том же дне не должен быть границей недели",
        )
    }

    @Test
    fun `activity without weeklyReset parses with empty list`() {
        val act = Activity(
            id = "q",
            kind = ActivityKind.STORY,
            title = "Q",
            steps = listOf(Step(id = "s1", condition = Condition(type = ConditionType.CHOICE))),
            source = ActivitySource.STATION,
        )

        assertTrue(act.weeklyReset.isEmpty(), "Старый контент не знает о сбросе")
    }
}
