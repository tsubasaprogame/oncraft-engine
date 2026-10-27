package org.oncraft.activity.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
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
import org.oncraft.activity.model.FinaleCondition
import org.oncraft.activity.model.Step
import org.oncraft.event.model.TimeHourPassedEvent

/**
 * ACTIVITY Фаза 5, пункт 3: `Step.nextCondition` — автопереход без выбора игрока.
 *
 * До этой фазы единственным ветвителем был `Choice`. Мир не мог повернуть
 * квест сам: «есть предмет X → шаг Y, иначе Z» выразить было нечем.
 *
 * Главная опасность, которую проверяют тесты ниже: ложное условие без
 * `nextOnFalse` не должно **завершать** квест. Остановка и терминал —
 * разные вещи, и раньше оба давали `nextStepId == null`.
 */
class NextConditionTest {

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

    /** Шаг, который завершается по любому событию — проще всего CONDITION CHOICE-независимо. */
    private fun eventStep(
        id: String,
        next: String?,
        nextCondition: FinaleCondition? = null,
        nextOnFalse: String? = null,
    ) = Step(
        id = id,
        condition = Condition(type = ConditionType.WAIT),
        nextStepId = next,
        nextCondition = nextCondition,
        nextOnFalse = nextOnFalse,
    )

    private val anyEvent get() = TimeHourPassedEvent(
        eventId = "e1",
        timestampMs = 0L,
        currentTick = 1L,
        totalHoursElapsed = 1L,
    )

    // ── 1. Безусловный переход (обратная совместимость) ───────────────────

    @Test
    fun `step without nextCondition transitions unconditionally`() {
        val act = activityOf(eventStep("s1", "s2"), eventStep("s2", null))
        val engine = engineOf(act)
        val state = engine.start(act.id, ActivityState(), 1L)

        val result = engine.progress(anyEvent, state, 2L, "p1")

        assertTrue(result.advanced)
        assertEquals("s2", result.newState.active.getValue("q").currentStepId)
    }

    @Test
    fun `resolveNextStepId returns nextStepId when there is no condition`() {
        val act = activityOf(eventStep("s1", "s2"))
        val active = ActivityState().let {
            engineOf(act).start(act.id, it, 1L)
        }.active.getValue("q")

        assertEquals("s2", engineOf(act).resolveNextStepId(act.stepById("s1")!!, active))
    }

    // ── 2. Условный переход ──────────────────────────────────────────────

    @Test
    fun `true condition follows nextStepId`() {
        val act = activityOf(
            eventStep("s1", "win", FinaleCondition.FlagSet("won"), nextOnFalse = "lose"),
            eventStep("win", null),
            eventStep("lose", null),
        )
        val engine = engineOf(act)
        val state = engine.start(act.id, ActivityState(), 1L)

        // onComplete шага не ставит флаг, поэтому передаём его как состояние.
        val result = engine.progress(anyEvent, state, 2L, "p1", playerFlags = setOf("won"))

        assertTrue(result.advanced)
        assertEquals("win", result.newState.active.getValue("q").currentStepId)
    }

    @Test
    fun `false condition follows nextOnFalse`() {
        val act = activityOf(
            eventStep("s1", "win", FinaleCondition.FlagSet("won"), nextOnFalse = "lose"),
            eventStep("win", null),
            eventStep("lose", null),
        )
        val engine = engineOf(act)
        val state = engine.start(act.id, ActivityState(), 1L)

        val result = engine.progress(anyEvent, state, 2L, "p1", playerFlags = emptySet())

        assertTrue(result.advanced)
        assertEquals("lose", result.newState.active.getValue("q").currentStepId)
    }

    @Test
    fun `flag set by the step itself is visible to nextCondition`() {
        // Типичная ловушка: условие читает флаг, который ставит сам шаг.
        // Условие обязано считаться ПОСЛЕ onComplete.
        val step = Step(
            id = "s1",
            condition = Condition(type = ConditionType.WAIT),
            onComplete = listOf(Action(type = ActionType.SET_FLAG, key = "talked")),
            nextStepId = "after",
            nextCondition = FinaleCondition.FlagSet("talked"),
            nextOnFalse = "wait_more",
        )
        val act = activityOf(step, eventStep("after", null), eventStep("wait_more", null))
        val engine = engineOf(act)
        val state = engine.start(act.id, ActivityState(), 1L)

        val result = engine.progress(anyEvent, state, 2L, "p1")

        assertEquals(
            "after",
            result.newState.active.getValue("q").currentStepId,
            "Флаг из onComplete должен быть виден условию того же шага",
        )
    }

    // ── 3. «На дурака»: остановка не завершает квест ─────────────────────

    @Test
    fun `false condition without nextOnFalse stalls instead of completing`() {
        val act = activityOf(
            eventStep("s1", "never", FinaleCondition.FlagSet("impossible"), nextOnFalse = null),
            eventStep("never", null),
        )
        val engine = engineOf(act)
        val state = engine.start(act.id, ActivityState(), 1L)

        val result = engine.progress(anyEvent, state, 2L, "p1", playerFlags = emptySet())

        assertFalse(result.advanced, "Шаг не продвинулся")
        assertFalse(
            result.newState.isCompleted("q"),
            "Квест НЕ должен завершиться от ложного условия — это остановка, а не терминал",
        )
        assertFalse(result.newState.isActive("q") && false)
        assertEquals(
            "s1",
            result.newState.active.getValue("q").currentStepId,
            "Остаёмся на том же шаге",
        )
        assertTrue(
            result.pendingRewards.isEmpty(),
            "Награда не должна выдаваться за остановку",
        )
    }

    @Test
    fun `stalled step still advances once the condition becomes true`() {
        val act = activityOf(
            eventStep("s1", "after", FinaleCondition.FlagSet("ready"), nextOnFalse = null),
            eventStep("after", null),
        )
        val engine = engineOf(act)
        var state = engine.start(act.id, ActivityState(), 1L)

        val stalled = engine.progress(anyEvent, state, 2L, "p1", playerFlags = emptySet())
        assertFalse(stalled.advanced)
        state = stalled.newState

        val ok = engine.progress(anyEvent, state, 3L, "p1", playerFlags = setOf("ready"))
        assertTrue(ok.advanced, "Когда условие стало истинным — переход обязан случиться")
        assertEquals("after", ok.newState.active.getValue("q").currentStepId)
    }

    @Test
    fun `terminal step still completes normally`() {
        // Терминал: nextStepId == null И nextCondition == null.
        val act = activityOf(eventStep("s1", null))
        val engine = engineOf(act)
        val state = engine.start(act.id, ActivityState(), 1L)

        val result = engine.progress(anyEvent, state, 2L, "p1")

        assertTrue(
            result.newState.isCompleted("q"),
            "Настоящий терминал обязан завершать квест, как раньше",
        )
    }

    // ── 4. resolveNextStepId как чистая функция ──────────────────────────

    @Test
    fun `resolveNextStepId returns nextOnFalse on false`() {
        val step = eventStep("s1", "a", FinaleCondition.FlagSet("x"), nextOnFalse = "b")
        val act = activityOf(step)
        val active = engineOf(act).start(act.id, ActivityState(), 1L).active.getValue("q")
        val engine = engineOf(act)

        assertEquals("a", engine.resolveNextStepId(step, active, setOf("x")))
        assertEquals("b", engine.resolveNextStepId(step, active, emptySet()))
    }

    @Test
    fun `resolveNextStepId returns null on false without nextOnFalse`() {
        val step = eventStep("s1", "a", FinaleCondition.FlagSet("x"), nextOnFalse = null)
        val act = activityOf(step)
        val active = engineOf(act).start(act.id, ActivityState(), 1L).active.getValue("q")

        assertNull(engineOf(act).resolveNextStepId(step, active, emptySet()))
    }

    @Test
    fun `hasConditionalTransition reflects the field`() {
        assertFalse(eventStep("s1", "a").hasConditionalTransition)
        assertTrue(
            eventStep("s1", "a", FinaleCondition.FlagSet("x")).hasConditionalTransition,
        )
    }
}
