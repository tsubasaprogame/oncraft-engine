package org.oncraft.activity.engine

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.activity.model.Action
import org.oncraft.activity.model.ActionType
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityKind
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.activity.model.ActivitySource
import org.oncraft.activity.model.ActivityState
import org.oncraft.activity.model.Choice
import org.oncraft.activity.model.Condition
import org.oncraft.activity.model.ConditionType
import org.oncraft.activity.model.FinaleCondition
import org.oncraft.activity.model.Step

/**
 * ACTIVITY Фаза 5, пункт 2: `STEP_VISITED` — циклы и повторы.
 *
 * Счётчик живёт в `ActiveActivity.visitedCounts` и его пишет **только движок**
 * при входе в шаг. Отдельно от `questStats` намеренно: в `questStats` пишет
 * и автор квеста (SET_QUEST_STAT/ADD_QUEST_STAT), то есть счётчик можно
 * случайно перетереть из JSON.
 */
class StepVisitedTest {

    private fun registryOf(activity: Activity): ActivityRegistry =
        ActivityRegistry().also { it.register(activity) }

    private fun engineOf(activity: Activity) = ActivityEngine(registryOf(activity))

    private fun activityOf(vararg steps: Step) = Activity(
        id = "q",
        kind = ActivityKind.STORY,
        title = "Q",
        steps = steps.toList(),
        source = ActivitySource.STATION,
    )

    private fun choiceStep(id: String, vararg choices: Choice) = Step(
        id = id,
        condition = Condition(type = ConditionType.CHOICE),
        choices = choices.toList(),
    )

    private fun goTo(target: String, id: String = "go_$target") =
        Choice(id = id, text = id, nextStepId = target)

    // ── 1. Счётчик ведётся при входе в шаг ───────────────────────────────

    @Test
    fun `start counts the entry step as visited once`() {
        val act = activityOf(choiceStep("s1", goTo("s2")), choiceStep("s2"))
        val state = engineOf(act).start(act.id, ActivityState(), 1L)

        assertEquals(1, state.active.getValue("q").visitCount("s1"))
        assertEquals(0, state.active.getValue("q").visitCount("s2"))
    }

    @Test
    fun `each transition increments the target step`() {
        val act = activityOf(
            choiceStep("s1", goTo("s2")),
            choiceStep("s2", goTo("s1", id = "back")),
        )
        val engine = engineOf(act)
        var state = engine.start(act.id, ActivityState(), 1L)

        state = engine.chooseStep(act.id, "go_s2", state, 2L, "p1").newState
        assertEquals(1, state.active.getValue("q").visitCount("s2"))

        state = engine.chooseStep(act.id, "back", state, 3L, "p1").newState
        assertEquals(2, state.active.getValue("q").visitCount("s1"), "s1 посещён дважды")
        assertEquals(1, state.active.getValue("q").visitCount("s2"))
    }

    @Test
    fun `revisiting many times accumulates`() {
        val act = activityOf(
            choiceStep("s1", goTo("s2")),
            choiceStep("s2", goTo("s1", id = "back")),
        )
        val engine = engineOf(act)
        var state = engine.start(act.id, ActivityState(), 1L)

        repeat(3) {
            state = engine.chooseStep(act.id, "go_s2", state, 2L, "p1").newState
            state = engine.chooseStep(act.id, "back", state, 3L, "p1").newState
        }

        val active = state.active.getValue("q")
        assertEquals(4, active.visitCount("s1"), "старт + 3 возврата")
        assertEquals(3, active.visitCount("s2"))
    }

    // ── 2. Условие STEP_VISITED ──────────────────────────────────────────

    @Test
    fun `visitCountMatches honours min and max`() {
        val c = Condition(type = ConditionType.STEP_VISITED, visitedStepId = "x", visitedMin = 1, visitedMax = 3)
        assertFalse(c.visitCountMatches(0))
        assertTrue(c.visitCountMatches(1))
        assertTrue(c.visitCountMatches(3))
        assertFalse(c.visitCountMatches(4))
    }

    @Test
    fun `only min set means no upper bound`() {
        val c = Condition(type = ConditionType.STEP_VISITED, visitedStepId = "x", visitedMin = 2)
        assertFalse(c.visitCountMatches(1))
        assertTrue(c.visitCountMatches(2))
        assertTrue(c.visitCountMatches(999), "Без max ограничения сверху нет")
    }

    @Test
    fun `STEP_VISITED condition advances the step when count fits`() {
        // s2 завершается, когда s1 посещён ровно 2 раза.
        val act = activityOf(
            choiceStep("s1", goTo("s2")),
            Step(
                id = "s2",
                condition = Condition(
                    type = ConditionType.STEP_VISITED,
                    visitedStepId = "s1",
                    visitedMin = 2,
                    visitedMax = 2,
                ),
                onComplete = listOf(Action(type = ActionType.GIVE_CREDITS, amount = 10)),
            ),
        )
        val engine = engineOf(act)
        var state = engine.start(act.id, ActivityState(), 1L)

        // Стоим на s2, но s1 посещён лишь 1 раз — условие ложно.
        state = engine.chooseStep(act.id, "go_s2", state, 2L, "p1").newState
        assertEquals("s2", state.active.getValue("q").currentStepId)
        assertFalse(
            engine.isStepConditionMet(act, state.active.getValue("q")),
            "При одном посещении s1 условие STEP_VISITED ложно",
        )

        // Имитируем второй заход в s1 и возврат на s2 (движок делает то же
        // само, если игрок реально сходит туда и обратно).
        val active = state.active.getValue("q")
        val twice = active.withVisit("s1")
        assertEquals(2, twice.visitCount("s1"))
        assertTrue(
            engine.isStepConditionMet(act, twice),
            "При двух посещениях s1 условие истинно",
        )
    }

    // ── 3. Обратная совместимость и сейв ─────────────────────────────────

    @Test
    fun `old save without visitedCounts reads as empty`() {
        val json = """
            {
              "activityId": "q",
              "currentStepId": "s1",
              "progress": 0
            }
        """.trimIndent()
        val mapper = ObjectMapper()
            .registerModule(KotlinModule.Builder().build())
            .configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

        val active = mapper.readValue(json, org.oncraft.activity.model.ActiveActivity::class.java)

        assertTrue(active.visitedCounts.isEmpty())
        assertEquals(0, active.visitCount("s1"), "Старый сейв: счётчиков нет, значит 0")
    }

    @Test
    fun `visitedCounts survive json round-trip`() {
        val mapper = ObjectMapper().registerModule(KotlinModule.Builder().build())
        val original = org.oncraft.activity.model.ActiveActivity(
            activityId = "q",
            currentStepId = "s1",
        ).withVisit("s1").withVisit("s1").withVisit("s2")

        val back = mapper.readValue(
            mapper.writeValueAsString(original),
            org.oncraft.activity.model.ActiveActivity::class.java,
        )

        assertEquals(2, back.visitCount("s1"))
        assertEquals(1, back.visitCount("s2"))
        assertEquals(original, back)
    }

    @Test
    fun `choice gated on StepVisited opens only after the step was seen`() {
        val gated = Choice(
            id = "recall",
            text = "Вспомнить, что здесь было",
            nextStepId = null,
            condition = FinaleCondition.StepVisited("s0"),
        )
        val act = activityOf(
            choiceStep("s0", goTo("s1")),
            choiceStep("s1", gated),
        )
        val engine = engineOf(act)
        var state = engine.start(act.id, ActivityState(), 1L)
        state = engine.chooseStep(act.id, "go_s1", state, 2L, "p1").newState

        // s0 посещён на старте → выбор должен быть доступен.
        val active = state.active.getValue("q")
        assertNotNull(act.stepById("s0"))
        assertTrue(
            engine.isChoiceAvailable(act, active, gated),
            "StepVisited должен читать реальный счётчик, а не null-провайдер",
        )
    }

    @Test
    fun `choice gated on an unvisited step stays locked`() {
        val gated = Choice(
            id = "recall",
            text = "Вспомнить",
            nextStepId = null,
            condition = FinaleCondition.StepVisited("never_visited"),
        )
        val act = activityOf(choiceStep("s1", gated))
        val engine = engineOf(act)
        val state = engine.start(act.id, ActivityState(), 1L)

        assertFalse(
            engine.isChoiceAvailable(act, state.active.getValue("q"), gated),
            "Непосещённый шаг не должен разблокировать выбор",
        )
    }
}
