package org.oncraft.turn

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TurnOrderTest {

    @Test
    fun `initiative is descending and equal initiative breaks by participant id`() {
        val scheduler = TurnScheduler(
            participants = listOf(
                actor("b", initiative = 10),
                actor("a", initiative = 10),
                actor("c", initiative = 30),
            ),
        )

        assertEquals(listOf("c", "a", "b"), scheduler.names())
        assertEquals("c", scheduler.next()?.name)
        assertEquals(1, scheduler.round)
    }

    @Test
    fun `side alternation groups teams and interleaves them round robin`() {
        val scheduler = TurnScheduler(
            config = TurnSchedulerConfig(TurnOrderMode.SIDE_ALTERNATION),
            participants = listOf(
                actor("a1", 30, team = "red"),
                actor("a2", 10, team = "red"),
                actor("b1", 20, team = "blue"),
                actor("b2", 5, team = "blue"),
                actor("solo", 25),
            ),
        )

        // red has the best initiative, then the singleton side, then blue. Members are
        // interleaved: first of every side, then the second of every side.
        assertEquals(listOf("a1", "solo", "b1", "a2", "b2"), scheduler.names())
    }

    @Test
    fun `initiative changes reorder upcoming turns but do not interrupt the active turn`() {
        val scheduler = TurnScheduler(
            participants = listOf(
                actor("a", 10),
                actor("b", 20),
                actor("c", 30),
            ),
        )

        assertEquals("c", scheduler.next()?.name)
        scheduler.setInitiative(pid("a"), 100)

        assertEquals(listOf("a", "c", "b"), scheduler.names())
        assertEquals("c", scheduler.currentName())

        scheduler.endTurn()
        assertEquals("a", scheduler.next()?.name)
    }

    @Test
    fun `add and remove rebuild the order without ending the active turn`() {
        val scheduler = TurnScheduler(
            participants = listOf(actor("a", 10), actor("b", 20)),
        )

        assertEquals(listOf("b", "a"), scheduler.names())
        scheduler.next()
        scheduler.add(actor("c", 15))
        assertEquals(listOf("b", "c", "a"), scheduler.names())

        scheduler.remove(pid("a"))
        assertEquals(listOf("b", "c"), scheduler.names())
        assertEquals("b", scheduler.currentName())

        scheduler.endTurn()
        assertEquals("c", scheduler.next()?.name)

        val events = scheduler.drainEvents()
        assertTrue(events.any { it is TurnEvent.ParticipantAdded })
        assertTrue(events.any { it is TurnEvent.ParticipantRemoved })
    }

    @Test
    fun `snapshot participants stay sorted by id regardless of the order mode`() {
        val scheduler = TurnScheduler(
            participants = listOf(actor("b", 20), actor("a", 10)),
        )

        assertEquals(listOf("b", "a"), scheduler.names())
        assertEquals(listOf("a", "b"), scheduler.snapshot().participants.map { it.id.name })
    }

    @Test
    fun `defeated participants leave the order and never receive a turn`() {
        val scheduler = TurnScheduler(
            participants = listOf(
                actor("a", 20),
                actor("b", 10),
                actor("c", 5),
            ),
        )

        scheduler.defeat(pid("b"))
        assertEquals(listOf("a", "c"), scheduler.names())

        assertEquals("a", scheduler.next()?.name)
        scheduler.endTurn()
        assertEquals("c", scheduler.next()?.name)
        scheduler.endTurn()
        assertEquals("a", scheduler.next()?.name)
        assertEquals(2, scheduler.round)

        val started = scheduler.drainEvents()
            .filterIsInstance<TurnEvent.TurnStarted>()
            .map { it.participant.name }
        assertEquals(listOf("a", "c", "a"), started)
        assertTrue(scheduler.participant(pid("b"))!!.defeated)
    }
}
