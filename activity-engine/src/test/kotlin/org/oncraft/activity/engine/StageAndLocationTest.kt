package org.oncraft.activity.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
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
import org.oncraft.activity.model.QuestStage
import org.oncraft.activity.model.StageRules
import org.oncraft.activity.model.Step
import org.oncraft.event.model.TimeHourPassedEvent

/**
 * ACTIVITY Фаза 5 (TD-237): `ADVANCE_DAY` двигает стадию, `CHECK_LOCATION`
 * проверяет место.
 *
 * Стадия считается **только на границе дня**. Если бы она пересчитывалась
 * на любом событии, квест становился бы `STALE` посреди того же дня и
 * игрок не понимал бы, почему.
 */
class StageAndLocationTest {

    private fun registryOf(activity: Activity): ActivityRegistry =
        ActivityRegistry().also { it.register(activity) }

    private val tick get() = TimeHourPassedEvent("e", 0L, 1L, 1L)

    /** Шаг, который продвигает день на N и остаётся активным. */
    private fun dayStep(toDay: Int) = Step(
        id = "s1",
        condition = Condition(type = ConditionType.WAIT),
        onComplete = listOf(Action(type = ActionType.ADVANCE_DAY, toDay = toDay)),
        nextStepId = "after",
    )

    private fun activityOf(
        rules: StageRules?,
        vararg steps: Step,
    ) = Activity(
        id = "q",
        kind = ActivityKind.STORY,
        title = "Q",
        steps = steps.toList() + Step(
            id = "after",
            condition = Condition(type = ConditionType.CHOICE),
        ),
        source = ActivitySource.STATION,
        stageRules = rules,
    )

    private fun stageAfterAdvance(rules: StageRules?, toDay: Int): QuestStage {
        val act = activityOf(rules, dayStep(toDay))
        val engine = ActivityEngine(registryOf(act))
        val started = engine.start(act.id, ActivityState(), 1L)
        val result = engine.progress(tick, started, 2L, "p1")
        return result.newState.active.getValue(act.id).stage
    }

    // ── 1. Стадия двигается на границе дня ───────────────────────────────

    @Test
    fun `quest starts fresh`() {
        val act = activityOf(StageRules(2, 2), dayStep(2))
        val engine = ActivityEngine(registryOf(act))
        val started = engine.start(act.id, ActivityState(), 1L)

        assertEquals(QuestStage.FRESH, started.active.getValue(act.id).stage)
    }

    @Test
    fun `advancing to freshDays keeps fresh`() {
        // freshDays=2: день 0 и 1 ещё FRESH. toDay=2 → elapsed=1 → FRESH.
        assertEquals(QuestStage.FRESH, stageAfterAdvance(StageRules(2, 2), toDay = 2))
    }

    @Test
    fun `advancing past freshDays becomes stale`() {
        // toDay=3 → elapsed=2 → STALE.
        assertEquals(QuestStage.STALE, stageAfterAdvance(StageRules(2, 2), toDay = 3))
    }

    @Test
    fun `advancing past fresh plus stale closes the quest`() {
        // toDay=5 → elapsed=4 → CLOSED.
        assertEquals(QuestStage.CLOSED, stageAfterAdvance(StageRules(2, 2), toDay = 5))
    }

    @Test
    fun `quest without stageRules never changes stage`() {
        assertEquals(QuestStage.FRESH, stageAfterAdvance(null, toDay = 99))
    }

    @Test
    fun `quest with empty rules never changes stage`() {
        assertEquals(QuestStage.FRESH, stageAfterAdvance(StageRules(0, 0), toDay = 99))
    }

    // ── 2. Идемпотентность и тик смены ───────────────────────────────────

    @Test
    fun `repeated advance on the same day does not change stage twice`() {
        val act = activityOf(StageRules(2, 2), dayStep(3))
        val engine = ActivityEngine(registryOf(act))
        var state = engine.start(act.id, ActivityState(), 1L)

        state = engine.progress(tick, state, 2L, "p1").newState
        val first = state.active.getValue(act.id)
        assertEquals(QuestStage.STALE, first.stage)

        // Повторное событие в том же дне: день уже 3, стадия та же.
        state = engine.progress(tick, state, 3L, "p1").newState
        val second = state.active.getValue(act.id)
        assertEquals(QuestStage.STALE, second.stage)
        assertEquals(
            first.stageChangedAtTick,
            second.stageChangedAtTick,
            "Тик смены не должен обновляться, если стадия не менялась",
        )
    }

    @Test
    fun `stageChangedAtTick is set when the stage actually changes`() {
        // StageRules(1,1): день 0 — FRESH, день 1 — STALE, день 2+ — CLOSED.
        // toDay=2 → elapsed=1 → STALE.
        val act = activityOf(StageRules(1, 1), dayStep(2))
        val engine = ActivityEngine(registryOf(act))
        val started = engine.start(act.id, ActivityState(), 1L)

        val result = engine.progress(tick, started, 42L, "p1")
        val active = result.newState.active.getValue(act.id)

        assertEquals(QuestStage.STALE, active.stage)
        assertEquals(42L, active.stageChangedAtTick, "Тик смены стадии берётся из вызова")
    }

    // ── 3. CHECK_LOCATION ────────────────────────────────────────────────

    @Test
    fun `CHECK_LOCATION is false without a provider`() {
        // Лучше не пропустить шаг, чем пропустить его в неправильном месте.
        val act = Activity(
            id = "q",
            kind = ActivityKind.STORY,
            title = "Q",
            steps = listOf(
                Step(
                    id = "s1",
                    condition = Condition(
                        type = ConditionType.CHECK_LOCATION,
                        locationId = "facility:earth_station",
                    ),
                    nextStepId = "after",
                ),
                Step(id = "after", condition = Condition(type = ConditionType.CHOICE)),
            ),
            source = ActivitySource.STATION,
        )
        val engine = ActivityEngine(registryOf(act))
        val started = engine.start(act.id, ActivityState(), 1L)

        assertFalse(engine.isStepConditionMet(act, started.active.getValue(act.id)))
    }

    @Test
    fun `CHECK_LOCATION is true when the provider confirms the place`() {
        val act = Activity(
            id = "q",
            kind = ActivityKind.STORY,
            title = "Q",
            steps = listOf(
                Step(
                    id = "s1",
                    condition = Condition(
                        type = ConditionType.CHECK_LOCATION,
                        locationId = "facility:earth_station",
                    ),
                    nextStepId = "after",
                ),
                Step(id = "after", condition = Condition(type = ConditionType.CHOICE)),
            ),
            source = ActivitySource.STATION,
        )
        val engine = ActivityEngine(registryOf(act), locationProvider = { loc -> loc == "facility:earth_station" })
        val started = engine.start(act.id, ActivityState(), 1L)

        assertTrue(engine.isStepConditionMet(act, started.active.getValue(act.id)))
    }

    @Test
    fun `CHECK_LOCATION with another place is false`() {
        val act = Activity(
            id = "q",
            kind = ActivityKind.STORY,
            title = "Q",
            steps = listOf(
                Step(
                    id = "s1",
                    condition = Condition(
                        type = ConditionType.CHECK_LOCATION,
                        locationId = "facility:sirius_station",
                    ),
                    nextStepId = "after",
                ),
                Step(id = "after", condition = Condition(type = ConditionType.CHOICE)),
            ),
            source = ActivitySource.STATION,
        )
        val engine = ActivityEngine(registryOf(act), locationProvider = { loc -> loc == "facility:earth_station" })
        val started = engine.start(act.id, ActivityState(), 1L)

        assertFalse(engine.isStepConditionMet(act, started.active.getValue(act.id)))
    }
}
