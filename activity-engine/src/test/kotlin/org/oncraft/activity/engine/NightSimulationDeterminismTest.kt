package org.oncraft.activity.engine

import org.junit.jupiter.api.Test
import org.oncraft.activity.model.Action
import org.oncraft.activity.model.ActionType
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityKind
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.activity.model.ActivitySource
import org.oncraft.activity.model.ActivityState
import org.oncraft.activity.model.ActiveActivity
import org.oncraft.activity.model.Choice
import org.oncraft.activity.model.Condition
import org.oncraft.activity.model.ConditionType
import org.oncraft.activity.model.Step
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Один и тот же выбор обязан давать один и тот же сохраняемый результат. */
class NightSimulationDeterminismTest {

    @Test
    fun `night simulation gives the same saved state on repeated runs`() {
        val activity = Activity(
            id = "nightquest",
            kind = ActivityKind.WORK,
            title = "Night quest",
            source = ActivitySource.STATION,
            steps = listOf(
                Step(
                    id = "d1_night",
                    condition = Condition(type = ConditionType.CHOICE),
                    day = 1,
                    choices = listOf(
                        Choice(
                            id = "wake",
                            text = "Проснуться",
                            nextStepId = "d2_morning",
                            onComplete = listOf(Action(type = ActionType.ADVANCE_DAY, toDay = 2)),
                        ),
                    ),
                ),
                Step(
                    id = "d2_morning",
                    condition = Condition(type = ConditionType.CHOICE),
                    day = 2,
                ),
            ),
        )

        val first = runNight(activity)
        val second = runNight(activity)

        assertEquals(first, second, "night simulation must not depend on Random.Default")
    }

    @Test
    fun `bot reaction gives the same chat log on repeated runs`() {
        val choiceId = (0 until 1000).map { "choice_$it" }.first { id ->
            Random("reactionquest|s1|$id".hashCode()).nextInt(100) < 15
        }
        val activity = Activity(
            id = "reactionquest",
            kind = ActivityKind.WORK,
            title = "Reaction quest",
            source = ActivitySource.STATION,
            steps = listOf(
                Step(
                    id = "s1",
                    condition = Condition(type = ConditionType.CHOICE),
                    choices = listOf(Choice(id = choiceId, text = "Дальше", nextStepId = "s2")),
                ),
                Step(id = "s2", condition = Condition(type = ConditionType.CHOICE)),
            ),
        )

        val first = assertNotNull(runChoice(activity, choiceId))
        val second = assertNotNull(runChoice(activity, choiceId))

        assertTrue(first.chatLog.isNotEmpty(), "test choice must trigger a bot reaction")
        assertEquals(first.chatLog, second.chatLog, "bot reaction must not depend on Random.Default")
    }

    private fun runNight(activity: Activity): ActiveActivity {
        val result = runChoice(activity, "wake")
        return assertNotNull(result, "activity must remain active after waking")
    }

    private fun runChoice(activity: Activity, choiceId: String): ActiveActivity? {
        val registry = ActivityRegistry().apply { register(activity) }
        val engine = ActivityEngine(registry)
        val started = engine.start(activity.id, ActivityState.EMPTY, currentTick = 0L)
        return engine.chooseStep(
            activityId = activity.id,
            choiceId = choiceId,
            currentState = started,
            currentTick = 1L,
            playerId = "player-1",
        ).newState.findActive(activity.id)
    }
}
