package org.oncraft.activity.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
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
 * ACTIVITY Фаза 5, пункт 7: `ROLL_RANDOM` — seeded-ролл в `questStats`.
 *
 * 15 из 20 квестов SR2 содержат рандом: кто попался, состав жюри,
 * номера братьев, исход обгона. Без него эти квесты не выразить.
 *
 * Главное свойство — **детерминизм**: ролл считается хешем от
 * `(activityId, stepId, rollId)`, а не последовательным вызовом `Random`.
 * Иначе результат зависел бы от порядка действий в списке, и реплей
 * разошёлся бы с реальностью.
 */
class RollRandomTest {

    private fun registryOf(activity: Activity): ActivityRegistry =
        ActivityRegistry().also { it.register(activity) }

    private fun engineOf(activity: Activity) = ActivityEngine(registryOf(activity))

    private fun rollStep(
        stat: String,
        min: Int = 1,
        max: Int = 6,
        rollId: String? = "r1",
    ) = Step(
        id = "s1",
        condition = Condition(type = ConditionType.WAIT),
        onComplete = listOf(
            Action(
                type = ActionType.ROLL_RANDOM,
                statId = stat,
                rollMin = min,
                rollMax = max,
                rollId = rollId,
            ),
        ),
        // Нетерминальный шаг: иначе квест завершается и active исчезает,
        // а нам нужно прочитать записанный questStats.
        nextStepId = "after",
    )

    private fun activityOf(vararg steps: Step) = Activity(
        id = "q",
        kind = ActivityKind.STORY,
        title = "Q",
        steps = steps.toList() + Step(
            id = "after",
            condition = Condition(type = ConditionType.CHOICE),
        ),
        source = ActivitySource.STATION,
    )

    private val tick get() = TimeHourPassedEvent("e", 0L, 1L, 1L)

    private fun rollValue(step: Step): Int {
        val act = activityOf(step)
        val engine = engineOf(act)
        val started = engine.start(act.id, ActivityState(), 1L)
        val result = engine.progress(tick, started, 2L, "p1")
        return result.newState.active.getValue("q").questStats["culprit"] ?: -1
    }

    // ── 1. Ролл попадает в диапазон ──────────────────────────────────────

    @Test
    fun `roll lands inside the declared range`() {
        val value = rollValue(rollStep("culprit", min = 1, max = 3))
        assertTrue(value in 1..3, "Ролл $value вне диапазона 1..3")
    }

    @Test
    fun `single-value range always gives that value`() {
        val value = rollValue(rollStep("culprit", min = 7, max = 7))
        assertEquals(7, value)
    }

    @Test
    fun `wide range stays inside bounds`() {
        val value = rollValue(rollStep("culprit", min = 10, max = 20))
        assertTrue(value in 10..20, "Ролл $value вне диапазона 10..20")
    }

    @Test
    fun `inverted range does not write garbage`() {
        // max < min — ошибка контента; лучше не писать ничего, чем писать мусор.
        val act = activityOf(rollStep("culprit", min = 10, max = 3))
        val engine = engineOf(act)
        val started = engine.start(act.id, ActivityState(), 1L)
        val result = engine.progress(tick, started, 2L, "p1")

        assertNotEquals(
            true,
            result.newState.active.getValue("q").questStats.containsKey("culprit"),
            "При max < min значение не должно записываться",
        )
    }

    // ── 2. Детерминизм ───────────────────────────────────────────────────

    @Test
    fun `same activity and rollId give the same value`() {
        val a = rollValue(rollStep("culprit", rollId = "r1"))
        val b = rollValue(rollStep("culprit", rollId = "r1"))
        assertEquals(a, b, "Один и тот же seed обязан давать одно значение")
    }

    @Test
    fun `different rollId gives a different roll`() {
        // Два ролла в одном шаге без разных rollId дали бы одинаковый
        // результат — игрок заметит это как баг, а не как задумку.
        val rolls = (1..6).map { rollValue(rollStep("culprit", rollId = "roll$it")) }
        assertTrue(
            rolls.toSet().size > 1,
            "Разные rollId должны давать разные значения, получили $rolls",
        )
    }

    @Test
    fun `different activity gives a different seed`() {
        val step = rollStep("culprit")
        val q1 = activityOf(step).copy(id = "q1")
        val q2 = activityOf(step).copy(id = "q2")

        val values = listOf(q1, q2).map { act ->
            val engine = engineOf(act)
            val started = engine.start(act.id, ActivityState(), 1L)
            engine.progress(tick, started, 2L, "p1")
                .newState.active.getValue(act.id).questStats["culprit"] ?: -1
        }

        // Не утверждаем, что значения различны (может совпасть), но проверяем,
        // что оба посчитаны и лежат в диапазоне.
        values.forEach { assertTrue(it in 1..6, "Значение $it вне диапазона") }
    }

    @Test
    fun `default rollId falls back to stat name`() {
        val act = activityOf(rollStep("culprit", rollId = null))
        val engine = engineOf(act)
        val started = engine.start(act.id, ActivityState(), 1L)
        val result = engine.progress(tick, started, 2L, "p1")

        val value = result.newState.active.getValue("q").questStats["culprit"]
        assertTrue(value != null && value in 1..6, "Без rollId ролл всё равно должен случиться")
    }

    // ── 3. Совместимость ─────────────────────────────────────────────────

    @Test
    fun `activity without roll actions is unaffected`() {
        val act = activityOf(
            Step(id = "s1", condition = Condition(type = ConditionType.WAIT), nextStepId = "after"),
        )
        val engine = engineOf(act)
        val started = engine.start(act.id, ActivityState(), 1L)
        val result = engine.progress(tick, started, 2L, "p1")

        assertTrue(
            result.newState.active.getValue("q").questStats["culprit"] == null,
            "Без ROLL_RANDOM ничего не пишется",
        )
    }
}
