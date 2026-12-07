package org.oncraft.activity.engine

import org.junit.jupiter.api.Test
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityKind
import org.oncraft.activity.model.ActivitySource
import org.oncraft.activity.model.Condition
import org.oncraft.activity.model.ConditionType
import org.oncraft.activity.model.Step
import org.oncraft.activity.model.Voice
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class QuestLogBuilderTest {

    private fun activity(
        authorLines: Map<String, String> = emptyMap(),
        customerLines: Map<String, String> = emptyMap(),
        compilerLines: List<String> = emptyList()
    ): Activity = Activity(
        id = "test",
        kind = ActivityKind.STORY,
        title = "Test",
        description = "",
        steps = listOf(
            Step(
                id = "step_1",
                condition = Condition(ConditionType.WAIT),
                nextStepId = null
            )
        ),
        source = ActivitySource.STATION,
        authorLines = authorLines,
        customerLines = customerLines,
        compilerLines = compilerLines
    )

    @Test
    fun empty_activity_returns_empty_log() {
        val log = QuestLogBuilder.build(
            activity = activity(),
            flags = emptySet(),
            questMode = "author_truth",
            playerId = "p1",
            startedAtTick = 0L,
            currentDay = 5
        )
        assertTrue(log.isEmpty())
    }

    @Test
    fun current_day_zero_returns_empty() {
        val log = QuestLogBuilder.build(
            activity = activity(),
            flags = emptySet(),
            questMode = null,
            playerId = "p1",
            startedAtTick = 0L,
            currentDay = 0
        )
        assertTrue(log.isEmpty())
    }

    @Test
    fun log_entries_sorted_by_day_then_voice() {
        val log = QuestLogBuilder.build(
            activity = activity(),
            flags = emptySet(),
            questMode = "author_truth",
            playerId = "p1",
            startedAtTick = 0L,
            currentDay = 5
        )
        // Сортировка: по (day, voice.ordinal)
        for (i in 0 until log.size - 1) {
            val a = log[i]
            val b = log[i + 1]
            val cmp = compareValuesBy(a, b, { it.day }, { it.voice.ordinal })
            assertTrue(cmp <= 0, "log not sorted: $a before $b")
        }
    }

    @Test
    fun author_voice_ordinal_is_lowest() {
        // Контракт: AUTHOR < CUSTOMER < COMPILER внутри дня
        assertTrue(Voice.AUTHOR.ordinal < Voice.CUSTOMER.ordinal)
        assertTrue(Voice.CUSTOMER.ordinal < Voice.COMPILER.ordinal)
    }
}
