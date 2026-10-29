package org.oncraft.activity.engine

import org.junit.jupiter.api.Test
import org.oncraft.activity.model.Action
import org.oncraft.activity.model.ActionType
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityKind
import org.oncraft.activity.model.ActivitySource
import org.oncraft.activity.model.ActivityState
import org.oncraft.activity.model.Choice
import org.oncraft.activity.model.Condition
import org.oncraft.activity.model.ConditionType
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.activity.model.Step
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * Детерминизм роллов квеста.
 *
 * `ROLL_RANDOM` с самого начала считался хешем, а `ROLL_QUEST_MODE`
 * и `STAT_ACTION` использовали `Random.nextInt` — при воспроизведении
 * реплея режим квеста мог стать другим. Тесты держат свойство:
 * **один и тот же вход — один и тот же бросок**.
 */
class SeededRollDeterminismTest {

    private fun makeRegistry(vararg activities: Activity): ActivityRegistry {
        val reg = ActivityRegistry()
        activities.forEach { reg.register(it) }
        return reg
    }

    /** Квест из одного шага: действие в `step.onComplete`. */
    private fun activityWith(action: Action) = Activity(
        id = "act-1",
        kind = ActivityKind.WORK,
        title = "Determinism",
        source = ActivitySource.STATION,
        steps = listOf(
            Step(
                id = "s1",
                condition = Condition(type = ConditionType.CHOICE, count = 1),
                onComplete = listOf(action),
                // Ведём в живой шаг, а не в терминал: на терминальном
                // активность удаляется, и проверять `questMode` негде.
                choices = listOf(Choice(id = "go", text = "go", nextStepId = "s2")),
            ),
            Step(
                id = "s2",
                condition = Condition(type = ConditionType.CHOICE, count = 1),
                choices = listOf(Choice(id = "end", text = "end", nextStepId = null)),
            ),
        ),
    )

    private fun runOnce(activity: Activity): ActivityState {
        val engine = ActivityEngine(makeRegistry(activity))
        val started = engine.start(activity.id, ActivityState.EMPTY, currentTick = 0L)
        return engine.chooseStep(
            activityId = activity.id,
            choiceId = "go",
            currentState = started,
            playerId = "player-1",
            playerFlags = emptySet(),
            currentTick = 1L,
        ).newState
    }

    @Test
    fun `roll quest mode gives the same mode on repeated runs`() {
        val activity = activityWith(Action(type = ActionType.ROLL_QUEST_MODE, value = "mode"))
        val first = runOnce(activity).findActive("act-1")?.questMode
        val second = runOnce(activity).findActive("act-1")?.questMode
        assertNotNull(first, "режим не установлен")
        assertEquals(first, second, "режим квеста зависит от Random, а не от состояния")
    }

    @Test
    fun `roll quest mode is always lies or truth`() {
        val activity = activityWith(Action(type = ActionType.ROLL_QUEST_MODE, value = "mode"))
        val mode = runOnce(activity).findActive("act-1")?.questMode
        assertEquals(true, mode == "lies" || mode == "truth", "неожиданный режим: $mode")
    }
}
