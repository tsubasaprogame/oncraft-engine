package org.oncraft.event.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/**
 * TD-230 Фаза 2: детерминизм идентификаторов и времени событий.
 *
 * Wall clock и UUID ломали реплей: при повторном прогоне одного лога
 * получались другие значения, и состояние расходилось на каком-нибудь
 * агрегате через час игры. Тесты закрепляют воспроизводимость.
 */
class EventFactoryDeterminismTest {

    @Test
    fun `time depends only on tick, not on wall clock`() {
        val a = EventFactory.at(100)
        Thread.sleep(2)
        val b = EventFactory.at(100)

        assertEquals(a, b, "один тик — одно время, независимо от момента вызова")
    }

    @Test
    fun `time is monotonic with tick`() {
        assertTrue(EventFactory.at(10) < EventFactory.at(11))
        assertTrue(EventFactory.at(0) < EventFactory.at(1))
    }

    @Test
    fun `tick zero gives zero time`() {
        assertEquals(0L, EventFactory.at(0))
    }

    @Test
    fun `time scales by tick length`() {
        assertEquals(
            EventFactory.MILLIS_PER_TICK * 5,
            EventFactory.at(5),
            "время линейно по тику",
        )
    }

    @Test
    fun `event built from factory time uses tick length`() {
        val tick = 77L
        val event = PlayerStateChangedEvent(
            eventId = EventFactory.nextId(),
            timestampMs = EventFactory.at(tick),
            playerId = "player-1",
        )

        assertEquals(tick * EventFactory.MILLIS_PER_TICK, event.timestampMs)
    }

    @Test
    fun `id is monotonic and unique within a run`() {
        val first = EventFactory.nextId()
        val second = EventFactory.nextId()

        assertNotEquals(first, second, "идентификаторы не повторяются")
        assertTrue(first.startsWith("evt-"), "человекочитаемый префикс")
    }

    @Test
    fun `id has no randomness`() {
        // Ключевое свойство: повторный прогон даёт тот же порядок.
        EventFactory.resetSequenceForTest()
        val run1 = (1..5).map { EventFactory.nextId() }

        EventFactory.resetSequenceForTest()
        val run2 = (1..5).map { EventFactory.nextId() }

        assertEquals(run1, run2, "последовательность воспроизводима при сбросе")
        assertEquals(listOf("evt-1", "evt-2", "evt-3", "evt-4", "evt-5"), run1)
    }
}
