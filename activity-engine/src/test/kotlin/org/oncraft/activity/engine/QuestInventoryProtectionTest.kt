package org.oncraft.activity.engine

import org.junit.jupiter.api.Test
import org.oncraft.activity.model.*
import org.oncraft.event.model.GameEvent
import org.oncraft.event.model.TimeHourPassedEvent
import kotlin.test.assertEquals

/**
 * Инвентарь квеста живёт в тех же `questStats`, что и авторские статы,
 * под префиксами `inventory.`, `applied.`, `check.`.
 *
 * Значит авторский стат с таким именем перезаписал бы инвентарь:
 * `ADD_QUEST_STAT("inventory.red_card", 99)` сделал бы вид, что у игрока
 * 99 предметов, а `ADD_QUEST_STAT(..., -99)` стёр бы настоящие.
 *
 * Проверяем, что движок такие ключи **игнорирует** — как системные статы.
 */
class QuestInventoryProtectionTest {

    private fun makeRegistry(vararg activities: Activity): ActivityRegistry {
        val reg = ActivityRegistry()
        activities.forEach { reg.register(it) }
        return reg
    }

    /**
     * Активность из двух шагов: `s1` ждёт WAIT-событие и при завершении
     * применяет [action]; `s2` — заглушка, чтобы не выходить в терминал.
     */
    private fun twoStepActivity(id: String, action: Action): Activity = Activity(
        id = id,
        kind = ActivityKind.WORK,
        title = id,
        steps = listOf(
            Step(
                id = "s1",
                condition = Condition(type = ConditionType.WAIT, count = 1),
                onComplete = listOf(action),
                nextStepId = "s2",
            ),
            Step(id = "s2", condition = Condition(type = ConditionType.CHOICE)),
        ),
        source = ActivitySource.STATION,
    )

    private fun statAction(key: String, amount: Long): Action =
        Action(type = ActionType.ADD_QUEST_STAT, key = key, amount = amount)

    /** Провести активность через s1 WAIT-событием и вернуть её questStats. */
    private fun questStatsAfterS1(activity: Activity): Map<String, Int> {
        val engine = ActivityEngine(makeRegistry(activity))
        var state = engine.start(activity.id, ActivityState.EMPTY, currentTick = 0L)
        val tickEvent: GameEvent = TimeHourPassedEvent(
            eventId = "e1",
            timestampMs = 0L,
            currentTick = 1L,
            totalHoursElapsed = 1L,
        )
        val result = engine.progress(tickEvent, state, 1L, playerId = "player")
        state = result.newState
        return state.findActive(activity.id)?.questStats ?: emptyMap()
    }

    @Test
    fun `ADD_QUEST_STAT cannot inflate quest inventory`() {
        val stats = questStatsAfterS1(
            twoStepActivity("q", statAction("inventory.red_card", 99L)),
        )
        assertEquals(
            0,
            QuestInventory.count(stats, "red_card"),
            "авторский ADD_QUEST_STAT не должен создавать предметы",
        )
    }

    @Test
    fun `ADD_QUEST_STAT cannot wipe existing quest inventory`() {
        val stats = questStatsAfterS1(
            twoStepActivity("q", statAction("inventory.red_card", -5L)),
        )
        assertEquals(
            null,
            stats["inventory.red_card"],
            "ключ инвентаря не должен быть тронут авторским действием",
        )
    }

    @Test
    fun `applied marker prefix is reserved`() {
        val stats = questStatsAfterS1(
            twoStepActivity("q", statAction("applied.s1.cmd", 1L)),
        )
        assertEquals(
            null,
            stats["applied.s1.cmd"],
            "маркер идемпотентности не должен ставиться из контента",
        )
    }

    @Test
    fun `check cache prefix is reserved`() {
        val stats = questStatsAfterS1(
            twoStepActivity("q", statAction("check.s1.item:x", 7L)),
        )
        assertEquals(
            null,
            stats["check.s1.item:x"],
            "кэш проверки не должен отравляться из контента",
        )
    }

    @Test
    fun `ordinary author stat still works`() {
        val stats = questStatsAfterS1(
            twoStepActivity("q", statAction("stability", 5L)),
        )
        assertEquals(
            5,
            stats["stability"],
            "обычный авторский стат должен работать как раньше",
        )
    }
}
