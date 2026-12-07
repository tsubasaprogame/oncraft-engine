package org.oncraft.app.slices.session

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.activity.model.ActiveActivity
import org.oncraft.activity.model.ActivityState
import org.oncraft.activity.model.Chat
import org.oncraft.activity.model.GroupActivity

/**
 * ACTIVITY Фаза 4b: запись в правильное место при наличии группы.
 *
 * ## Дефект, который этот тест держит
 *
 * `SocialSessionOrchestrator` писал чат и соцдействия прямо
 * в `state.activities`, а `stateOfGroup` в коопе читает
 * `group.stateOf(playerId)` — то есть **личную доску**.
 *
 * Без зеркалирования в доску сообщения и правки соцдействий уходили бы
 * в состояние, которое в коопе никто не читает: игрок видел бы анимацию
 * набора без своего пузыря в чате — ровно тот класс, что уже ловили
 * с `pendingChat` и `STEP_VISITED`.
 *
 * Проверяется свойство модели, а не оркестратора: после записи
 * с `forceCoop = true` доска игрока должна содержать то же состояние,
 * что и `activities`.
 */
class GroupWriteTargetTest {

    private fun active(messages: List<String>) = ActiveActivity(
        activityId = "q",
        currentStepId = "s1",
        chatLog = messages.map { Chat.player(day = 1, text = it) },
    )

    private fun stateOf(vararg actives: Pair<String, ActiveActivity>) =
        ActivityState(active = actives.toMap())

    @Test
    fun `solo write goes to shared and stays solo`() {
        val updated = stateOf("q" to active(listOf("привет")))

        val group = GroupActivity().withStateOf("me", updated)

        assertTrue(group.isSolo)
        assertEquals(1, group.stateOf("me").active.getValue("q").chatLog.size)
    }

    @Test
    fun `coop write lands on the player board`() {
        val updated = stateOf("q" to active(listOf("привет", "ответ")))

        val group = GroupActivity().withStateOf("me", updated, forceCoop = true)

        // Доска содержит сообщения — их увидит stateOfGroup.
        assertEquals(2, group.stateOf("me").active.getValue("q").chatLog.size)
    }

    @Test
    fun `coop write does not touch another player`() {
        val alice = stateOf("q" to active(listOf("алиса")))
        val bob = stateOf("q" to active(listOf("боб")))

        val group = GroupActivity()
            .withStateOf("alice", alice, forceCoop = true)
            .withStateOf("bob", bob, forceCoop = true)

        assertEquals(1, group.stateOf("alice").active.getValue("q").chatLog.size)
        assertEquals(1, group.stateOf("bob").active.getValue("q").chatLog.size)
    }

    @Test
    fun `player reading own board sees what was written`() {
        // Прямая проверка свойства: пишем — читаем то же самое.
        val updated = stateOf("q" to active(listOf("сообщение")))
        val group = GroupActivity().withStateOf("me", updated, forceCoop = true)

        val read = group.stateOf("me")
        assertEquals(
            updated.active.getValue("q").chatLog,
            read.active.getValue("q").chatLog,
            "Записали и прочитали одно и то же",
        )
    }
}
