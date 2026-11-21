package org.oncraft.activity.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Слияние состояния активности при кооперативной записи.
 *
 * ## Дефект, который эти тесты держат
 *
 * `GroupActivity.withStateOf` заменял доску игрока целиком. В соло это
 * безопасно, в коопе — теряет изменения молча: две стороны пишут один шаг,
 * и побеждает последняя. Игрок видит откат прогресса без причины.
 *
 * Тесты проверяют не «кто прав», а то, что **совместимое не теряется**,
 * а несовместимое явно возвращается вызывающему.
 */
class ActivityMergeTest {

    private fun active(
        step: String = "s1",
        progress: Int = 0,
        stats: Map<String, Int> = emptyMap(),
        chat: List<String> = emptyList(),
        ready: Boolean = false,
    ) = ActiveActivity(
        activityId = "q",
        currentStepId = step,
        progress = progress,
        questStats = stats,
        readyToTurnIn = ready,
        chatLog = chat.map { Chat.player(day = 1, text = it) },
    )

    @Test
    fun `stats from both sides survive`() {
        val current = active(stats = mapOf("speed" to 3, "compat" to 1))
        val incoming = active(stats = mapOf("speed" to 1, "stability" to 7))

        val result = assertIs<MergeOutcome.Merged>(ActivityMerge.merge(current, incoming))

        assertEquals(3, result.state.questStats["speed"], "берётся максимум, а не последнее значение")
        assertEquals(1, result.state.questStats["compat"])
        assertEquals(7, result.state.questStats["stability"])
    }

    @Test
    fun `chat messages from both sides are kept`() {
        val current = active(chat = listOf("моё"))
        val incoming = active(chat = listOf("чужое"))

        val result = assertIs<MergeOutcome.Merged>(ActivityMerge.merge(current, incoming))

        assertEquals(2, result.state.chatLog.size)
        assertEquals(
            listOf("моё", "чужое"),
            result.state.chatLog.map { it.text },
            "порядок: сначала история текущей стороны",
        )
    }

    @Test
    fun `duplicate chat messages are not doubled`() {
        val current = active(chat = listOf("одно и то же"))
        val incoming = active(chat = listOf("одно и то же"))

        val result = assertIs<MergeOutcome.Merged>(ActivityMerge.merge(current, incoming))

        assertEquals(1, result.state.chatLog.size)
    }

    @Test
    fun `progress takes the maximum inside one step`() {
        val result = assertIs<MergeOutcome.Merged>(
            ActivityMerge.merge(active(progress = 2), active(progress = 5)),
        )

        assertEquals(5, result.state.progress)
    }

    @Test
    fun `step divergence is a conflict without an authority`() {
        val outcome = ActivityMerge.merge(active(step = "s1"), active(step = "s2"))

        val conflict = assertIs<MergeOutcome.Conflict>(outcome)
        assertTrue(conflict.reason.contains("Шаг расходится"))
    }

    @Test
    fun `step divergence resolves by the named authority`() {
        val outcome = ActivityMerge.merge(
            current = active(step = "s1"),
            incoming = active(step = "s2"),
            authorityWhoseStep = ActivityMerge.AUTHORITY_INCOMING,
        )

        val merged = assertIs<MergeOutcome.Merged>(outcome)
        assertEquals("s2", merged.state.currentStepId)
    }

    @Test
    fun `progress resets on step change instead of being summed`() {
        val outcome = ActivityMerge.merge(
            current = active(step = "s1", progress = 4),
            incoming = active(step = "s2", progress = 1),
            authorityWhoseStep = ActivityMerge.AUTHORITY_INCOMING,
        )

        val merged = assertIs<MergeOutcome.Merged>(outcome)
        assertEquals(
            1,
            merged.state.progress,
            "прогресс принадлежит шагу: при смене он берётся у победившей стороны",
        )
    }

    @Test
    fun `different activities cannot be merged`() {
        val current = ActiveActivity(activityId = "q1", currentStepId = "s1")
        val incoming = ActiveActivity(activityId = "q2", currentStepId = "s1")

        val conflict = assertIs<MergeOutcome.Conflict>(ActivityMerge.merge(current, incoming))
        assertTrue(conflict.reason.contains("Разные активности"))
    }

    @Test
    fun `readyToTurnIn is monotone within a merge`() {
        val result = assertIs<MergeOutcome.Merged>(
            ActivityMerge.merge(active(ready = false), active(ready = true)),
        )

        assertTrue(result.state.readyToTurnIn, "готовая к сдаче активность не откатывается")
    }

    @Test
    fun `conflicting quest modes are reported as a loss`() {
        val current = active().copy(questMode = "lies")
        val incoming = active().copy(questMode = "truth")

        val outcome = ActivityMerge.merge(current, incoming)

        val lossy = assertIs<MergeOutcome.MergedWithLoss>(outcome)
        assertTrue(lossy.lostFields.contains("questMode"))
        assertEquals("truth", lossy.state.questMode)
    }

    @Test
    fun `empty quest mode does not count as a loss`() {
        val current = active().copy(questMode = null)
        val incoming = active().copy(questMode = "truth")

        val outcome = ActivityMerge.merge(current, incoming)

        assertIs<MergeOutcome.Merged>(outcome)
        assertEquals("truth", outcome.state.questMode)
    }

    @Test
    fun `earlier step start tick wins`() {
        val current = active().copy(currentStepStartedAtTick = 100L)
        val incoming = active().copy(currentStepStartedAtTick = 40L)

        val result = assertIs<MergeOutcome.Merged>(ActivityMerge.merge(current, incoming))

        assertEquals(40L, result.state.currentStepStartedAtTick)
    }

    @Test
    fun `nested bot stats merge per key`() {
        val current = active().copy(botStats = mapOf("bot_1" to mapOf("speed" to 10, "compat" to 5)))
        val incoming = active().copy(botStats = mapOf("bot_1" to mapOf("speed" to 12), "bot_2" to mapOf("speed" to 3)))

        val result = assertIs<MergeOutcome.Merged>(ActivityMerge.merge(current, incoming))

        assertEquals(12, result.state.botStats.getValue("bot_1")["speed"])
        assertEquals(5, result.state.botStats.getValue("bot_1")["compat"])
        assertEquals(3, result.state.botStats.getValue("bot_2")["speed"])
    }

    // --- GroupActivity.mergeStateOf ---

    @Test
    fun `group merge keeps activities missing on the current side`() {
        val current = ActivityState(active = mapOf("q" to active(stats = mapOf("speed" to 1))))
        val incoming = ActivityState(
            active = mapOf(
                "q" to active(stats = mapOf("compat" to 2)),
                "other" to ActiveActivity(activityId = "other", currentStepId = "x"),
            ),
        )
        val group = GroupActivity().withStateOf("me", current, forceCoop = true)

        val (merged, notes) = group.mergeStateOf("me", incoming)

        assertTrue(notes.isEmpty(), "конфликтов нет: $notes")
        assertEquals(2, merged.stateOf("me").active.size)
        assertEquals(1, merged.stateOf("me").active.getValue("q").questStats["speed"])
        assertEquals(2, merged.stateOf("me").active.getValue("q").questStats["compat"])
    }

    @Test
    fun `group merge reports conflict but keeps current version`() {
        val current = ActivityState(active = mapOf("q" to active(step = "s1")))
        val incoming = ActivityState(active = mapOf("q" to active(step = "s9")))
        val group = GroupActivity().withStateOf("me", current, forceCoop = true)

        val (merged, notes) = group.mergeStateOf("me", incoming)

        assertEquals(1, notes.size)
        assertTrue(notes.single().contains("conflict"))
        assertEquals(
            "s1",
            merged.stateOf("me").active.getValue("q").currentStepId,
            "при конфликте остаётся текущая версия, а не входящая",
        )
    }

    @Test
    fun `group merge in solo writes straight through`() {
        val incoming = ActivityState(active = mapOf("q" to active()))
        val group = GroupActivity()

        val (merged, notes) = group.mergeStateOf("me", incoming)

        assertTrue(notes.isEmpty())
        assertTrue(merged.isSolo)
        assertTrue(merged.stateOf("me").active.containsKey("q"))
    }
}
