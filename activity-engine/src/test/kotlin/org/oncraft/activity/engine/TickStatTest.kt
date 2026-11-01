package org.oncraft.activity.engine

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityKind
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.activity.model.ActivitySource
import org.oncraft.activity.model.ActivityState
import org.oncraft.activity.model.Choice
import org.oncraft.activity.model.Condition
import org.oncraft.activity.model.ConditionType
import org.oncraft.activity.model.Step
import org.oncraft.activity.model.TickStat

/**
 * ACTIVITY Фаза 5, пункт 11: `Step.tickStats` — ресурс на входе в шаг.
 *
 * Нужен квестам с исчерпаемым ресурсом: «Эдельвейс» — кислород,
 * «Стелс» — боеприпасы, «Музыкальный фестиваль» — время.
 *
 * Главная опасность — фарм: если `tickStats` применяется на каждом входе,
 * игрок бесконечно ходит по кругу между двумя шагами и восстанавливает
 * ресурс. Поэтому тик — только при первом входе.
 */
class TickStatTest {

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

    private fun choiceStep(id: String, vararg next: Pair<String, String>) = Step(
        id = id,
        condition = Condition(type = ConditionType.CHOICE),
        choices = next.map { (choiceId, target) ->
            Choice(id = choiceId, text = choiceId, nextStepId = target)
        },
    )

    private fun tickStep(id: String, vararg ticks: TickStat, next: String? = null) = Step(
        id = id,
        condition = Condition(type = ConditionType.CHOICE),
        tickStats = ticks.toList(),
        choices = next?.let { listOf(Choice(id = "go", text = "go", nextStepId = it)) } ?: emptyList(),
    )

    private fun questStatsOf(state: ActivityState, id: String = "q") =
        state.active.getValue(id).questStats

    // ── 1. Применение при первом входе ───────────────────────────────────

    @Test
    fun `tick stat is applied when entering the step`() {
        val act = activityOf(choiceStep("s1", "go" to "s2"), tickStep("s2", TickStat("oxygen", -10)))
        val engine = engineOf(act)
        var state = engine.start(act.id, ActivityState(), 1L)

        state = engine.chooseStep(act.id, "go", state, 2L, "p1").newState

        assertEquals(
            0,
            questStatsOf(state)["oxygen"],
            "Ресурс не был задан: 0 - 10 клампится в 0, а не в минус",
        )
    }

    @Test
    fun `tick stat reduces an existing resource`() {
        val act = activityOf(choiceStep("s1", "go" to "s2"), tickStep("s2", TickStat("oxygen", -10)))
        val engine = engineOf(act)
        var state = engine.start(act.id, ActivityState(), 1L)
        val active = state.active.getValue(act.id)
        state = state.withActive(active.copy(questStats = active.questStats + ("oxygen" to 50)))

        state = engine.chooseStep(act.id, "go", state, 2L, "p1").newState

        assertEquals(40, questStatsOf(state)["oxygen"])
    }

    @Test
    fun `tick stat never goes below zero`() {
        val act = activityOf(choiceStep("s1", "go" to "s2"), tickStep("s2", TickStat("oxygen", -100)))
        val engine = engineOf(act)
        var state = engine.start(act.id, ActivityState(), 1L)
        val active = state.active.getValue(act.id)
        state = state.withActive(active.copy(questStats = active.questStats + ("oxygen" to 15)))

        state = engine.chooseStep(act.id, "go", state, 2L, "p1").newState

        assertEquals(0, questStatsOf(state)["oxygen"], "Отрицательный ресурс — ошибка модели, а не долг")
    }

    @Test
    fun `positive tick stat increases the resource`() {
        val act = activityOf(choiceStep("s1", "go" to "s2"), tickStep("s2", TickStat("morale", 5)))
        val engine = engineOf(act)
        var state = engine.start(act.id, ActivityState(), 1L)

        state = engine.chooseStep(act.id, "go", state, 2L, "p1").newState

        assertEquals(5, questStatsOf(state)["morale"])
    }

    @Test
    fun `start step applies its own tick stats`() {
        val act = activityOf(tickStep("s1", TickStat("oxygen", -5)))
        val engine = engineOf(act)
        val state = engine.start(act.id, ActivityState(), 1L)

        assertEquals(0, questStatsOf(state)["oxygen"], "Первый вход тоже применяет тик")
    }

    // ── 2. Защита от фарма ───────────────────────────────────────────────

    @Test
    fun `returning to the same step does not tick again`() {
        // Точка возврата не должна быть источником ресурса.
        val act = activityOf(
            choiceStep("s1", "go" to "s2"),
            tickStep("s2", TickStat("oxygen", -10), next = "s3"),
            choiceStep("s3", "back" to "s2"),
        )
        val engine = engineOf(act)
        var state = engine.start(act.id, ActivityState(), 1L)
        val seeded = state.active.getValue(act.id)
        state = state.withActive(seeded.copy(questStats = seeded.questStats + ("oxygen" to 100)))

        state = engine.chooseStep(act.id, "go", state, 2L, "p1").newState
        assertEquals(90, questStatsOf(state)["oxygen"], "Первый вход списывает")

        state = engine.chooseStep(act.id, "go", state, 3L, "p1").newState
        state = engine.chooseStep(act.id, "back", state, 4L, "p1").newState
        assertEquals(90, questStatsOf(state)["oxygen"], "Повторный вход не должен списывать снова")
    }

    @Test
    fun `many round trips never drain or refill the resource`() {
        val act = activityOf(
            choiceStep("s1", "go" to "s2"),
            tickStep("s2", TickStat("ammo", -3), next = "s3"),
            choiceStep("s3", "back" to "s2"),
        )
        val engine = engineOf(act)
        var state = engine.start(act.id, ActivityState(), 1L)
        val seeded = state.active.getValue(act.id)
        state = state.withActive(seeded.copy(questStats = seeded.questStats + ("ammo" to 12)))

        repeat(5) {
            state = engine.chooseStep(act.id, "go", state, 2L, "p1").newState
            state = engine.chooseStep(act.id, "back", state, 3L, "p1").newState
        }

        assertEquals(9, questStatsOf(state)["ammo"], "Тик ровно один раз, несмотря на пять кругов")
    }

    // ── 3. Защита системных статов ───────────────────────────────────────

    @Test
    fun `tick stat cannot touch the quest calendar`() {
        // tickStat на current_day сломал бы и день, и стадию.
        val act = activityOf(choiceStep("s1", "go" to "s2"), tickStep("s2", TickStat("current_day", -5)))
        val engine = engineOf(act)
        var state = engine.start(act.id, ActivityState(), 1L)

        state = engine.chooseStep(act.id, "go", state, 2L, "p1").newState

        assertTrue(
            (questStatsOf(state)["current_day"] ?: 0) >= 0,
            "Системный стат не должен уходить в минус",
        )
    }

    // ── 4. Совместимость ─────────────────────────────────────────────────

    @Test
    fun `step without tickStats changes nothing`() {
        val act = activityOf(choiceStep("s1", "go" to "s2"), choiceStep("s2"))
        val engine = engineOf(act)
        var state = engine.start(act.id, ActivityState(), 1L)
        val seeded = state.active.getValue(act.id)
        state = state.withActive(seeded.copy(questStats = seeded.questStats + ("oxygen" to 50)))

        state = engine.chooseStep(act.id, "go", state, 2L, "p1").newState

        assertEquals(50, questStatsOf(state)["oxygen"], "Без объявленных тиков ресурс не трогается")
    }
}
