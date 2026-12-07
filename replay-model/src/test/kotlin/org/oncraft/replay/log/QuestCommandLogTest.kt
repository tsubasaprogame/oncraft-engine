package org.oncraft.replay.log

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.oncraft.replay.model.CommandKind

/**
 * ACTIVITY Фаза 5, пункт 7: квестовые команды в журнале реплея.
 *
 * До этой фазы `CommandKind` содержал только корабль и бой: ни одно действие
 * квеста в лог не попадало, и расхождение реплея было невидимым до
 * несовпадения финала.
 */
class QuestCommandLogTest {

    @Test
    fun `quest command kinds exist`() {
        // Без этих констант ActivitySlices нечем записать квестовое действие.
        val kinds = CommandKind.entries.map { it.name }
        listOf("QUEST_INPUT", "QUEST_CHOICE", "QUEST_STEP", "QUEST_ROLL").forEach {
            assertTrue(it in kinds, "CommandKind.$it отсутствует")
        }
    }

    @Test
    fun `quest choice is recorded with activity and choice ids`() {
        val log = CommandLog()

        log.append(
            tick = 5L,
            playerId = "p1",
            kind = CommandKind.QUEST_CHOICE,
            payload = CommandPayload.encode(
                mapOf("activityId" to "detective_case", "choiceId" to "inspect_body"),
            ),
        )

        val entry = log.snapshot().single()
        assertEquals(CommandKind.QUEST_CHOICE, entry.kind)
        assertEquals(5L, entry.tick)
        assertTrue(entry.payload.contains("detective_case"))
        assertTrue(entry.payload.contains("inspect_body"))
    }

    @Test
    fun `quest input is recorded with the entered value`() {
        val log = CommandLog()

        log.append(
            tick = 1L,
            playerId = "p1",
            kind = CommandKind.QUEST_INPUT,
            payload = CommandPayload.encode(
                mapOf("activityId" to "q", "value" to "2, 3, 1, 2"),
            ),
        )

        val entry = log.snapshot().single()
        assertEquals(CommandKind.QUEST_INPUT, entry.kind)
        assertTrue(entry.payload.contains("2, 3, 1, 2"))
    }

    @Test
    fun `quest commands keep monotonic sequence and tick order`() {
        val log = CommandLog()

        log.append(1L, "p1", CommandKind.QUEST_INPUT, "{}")
        log.append(1L, "p1", CommandKind.QUEST_CHOICE, "{}")
        log.append(2L, "p1", CommandKind.QUEST_STEP, "{}")

        val snapshot = log.snapshot()
        val seq = snapshot.map { it.sequence }
        assertEquals(seq.sorted(), seq, "sequence монотонно растёт")
        assertEquals(listOf(1L, 1L, 2L), snapshot.map { it.tick })
    }

    @Test
    fun `quest commands survive round-trip through payload encoding`() {
        val encoded = CommandPayload.encode(mapOf("activityId" to "q", "value" to "код 3060"))
        val decoded = CommandPayload.decode(encoded, Map::class.java)

        assertEquals("q", decoded?.get("activityId"))
        assertEquals("код 3060", decoded?.get("value"))
    }
}
