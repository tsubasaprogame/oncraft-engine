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
import org.oncraft.activity.model.MinigameRef
import org.oncraft.activity.model.Step

/**
 * ACTIVITY Фаза 5: мини-игра как шаг квеста.
 *
 * Контракт `Minigame` живёт в отдельном модуле; здесь проверяется
 * **проводка**: исход игры превращается в действия и двигает шаг.
 *
 * Исход передаётся строкой намеренно: `:activity-engine` не зависит
 * от `:minigame-model`, иначе движок квестов начал бы знать
 * про «Бомбер» и «Цитадели».
 */
class MinigameStepTest {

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

    private fun gameStep(ref: MinigameRef?, next: String? = "after") = Step(
        id = "s1",
        condition = Condition(type = ConditionType.CHOICE),
        minigame = ref,
        nextStepId = next,
    )

    private fun afterStep() = Step(
        id = "after",
        condition = Condition(type = ConditionType.CHOICE),
    )

    // ── 1. Исход двигает шаг ─────────────────────────────────────────────

    @Test
    fun `win advances the step`() {
        val act = activityOf(gameStep(MinigameRef("bomber")), afterStep())
        val engine = engineOf(act)
        val state = engine.start(act.id, ActivityState(), 1L)

        val result = engine.completeMinigame(act.id, "win", state, 2L, "p1")

        assertTrue(result.advanced)
        assertEquals("after", result.newState.active.getValue(act.id).currentStepId)
    }

    @Test
    fun `lose advances the step too, actions decide the difference`() {
        // Поражение не обязано завершать квест: автор может увести
        // на другой шаг через nextOnFalse или отдельное действие.
        val act = activityOf(gameStep(MinigameRef("bomber")), afterStep())
        val engine = engineOf(act)
        val state = engine.start(act.id, ActivityState(), 1L)

        val result = engine.completeMinigame(act.id, "lose", state, 2L, "p1")

        assertTrue(result.advanced)
        assertEquals("after", result.newState.active.getValue(act.id).currentStepId)
    }

    @Test
    fun `terminal game step completes the quest`() {
        val act = activityOf(gameStep(MinigameRef("bomber"), next = null))
        val engine = engineOf(act)
        val state = engine.start(act.id, ActivityState(), 1L)

        val result = engine.completeMinigame(act.id, "win", state, 2L, "p1")

        assertTrue(result.newState.isCompleted(act.id))
    }

    // ── 2. Действия по исходу ────────────────────────────────────────────

    @Test
    fun `onWin actions are applied`() {
        val ref = MinigameRef(
            gameId = "bomber",
            onWin = listOf(Action(type = ActionType.ADD_QUEST_STAT, key = "won", amount = 1)),
        )
        val act = activityOf(gameStep(ref), afterStep())
        val engine = engineOf(act)
        val state = engine.start(act.id, ActivityState(), 1L)

        val result = engine.completeMinigame(act.id, "win", state, 2L, "p1")

        assertEquals(1, result.newState.active.getValue(act.id).questStats["won"])
    }

    @Test
    fun `onLose actions are applied instead of onWin`() {
        val ref = MinigameRef(
            gameId = "bomber",
            onWin = listOf(Action(type = ActionType.ADD_QUEST_STAT, key = "won", amount = 1)),
            onLose = listOf(Action(type = ActionType.ADD_QUEST_STAT, key = "lost", amount = 1)),
        )
        val act = activityOf(gameStep(ref), afterStep())
        val engine = engineOf(act)
        val state = engine.start(act.id, ActivityState(), 1L)

        val result = engine.completeMinigame(act.id, "lose", state, 2L, "p1")

        val stats = result.newState.active.getValue(act.id).questStats
        assertEquals(1, stats["lost"])
        assertFalse(stats.containsKey("won"), "Ветки исходов не должны смешиваться")
    }

    @Test
    fun `flag from onWin is queued for the player layer`() {
        // SET_FLAG живёт в PlayerState, а не в questStats — движок
        // отдаёт его наверх через pendingActions.
        val ref = MinigameRef(
            gameId = "bomber",
            onWin = listOf(Action(type = ActionType.SET_FLAG, key = "bomber_cleared")),
        )
        val act = activityOf(gameStep(ref), afterStep())
        val engine = engineOf(act)
        val state = engine.start(act.id, ActivityState(), 1L)

        val result = engine.completeMinigame(act.id, "win", state, 2L, "p1")

        assertTrue(
            result.pendingActions.any { it.key == "bomber_cleared" },
            "Флаг должен уйти в очередь, получено: ${result.pendingActions}",
        )
    }

    // ── 3. Защита от мусора ──────────────────────────────────────────────

    @Test
    fun `unknown outcome changes nothing`() {
        val act = activityOf(gameStep(MinigameRef("bomber")), afterStep())
        val engine = engineOf(act)
        val state = engine.start(act.id, ActivityState(), 1L)

        val result = engine.completeMinigame(act.id, "victory", state, 2L, "p1")

        assertFalse(result.advanced, "Неизвестный исход не должен двигать квест")
        assertEquals(state, result.newState)
    }

    @Test
    fun `step without minigame changes nothing`() {
        val act = activityOf(gameStep(null), afterStep())
        val engine = engineOf(act)
        val state = engine.start(act.id, ActivityState(), 1L)

        val result = engine.completeMinigame(act.id, "win", state, 2L, "p1")

        assertFalse(result.advanced)
    }

    @Test
    fun `inactive activity changes nothing`() {
        val act = activityOf(gameStep(MinigameRef("bomber")), afterStep())
        val engine = engineOf(act)

        val result = engine.completeMinigame(act.id, "win", ActivityState(), 2L, "p1")

        assertFalse(result.advanced, "Незапущенный квест нельзя завершить игрой")
    }

    @Test
    fun `outcome is case insensitive`() {
        val act = activityOf(gameStep(MinigameRef("bomber")), afterStep())
        val engine = engineOf(act)
        val state = engine.start(act.id, ActivityState(), 1L)

        assertTrue(engine.completeMinigame(act.id, "WIN", state, 2L, "p1").advanced)
    }

    // ── 4. Модель шага ───────────────────────────────────────────────────

    @Test
    fun `step without minigame parses`() {
        val step = Step(id = "s1", condition = Condition(type = ConditionType.CHOICE))
        assertFalse(step.hasMinigame)
    }

    @Test
    fun `blank gameId is rejected`() {
        assertTrue(
            runCatching { MinigameRef(gameId = "  ") }.isFailure,
            "Пустой gameId — ошибка конфига",
        )
    }
}
