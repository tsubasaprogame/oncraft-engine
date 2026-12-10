package org.oncraft.turn

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TurnLifecycleTest {

    @Test
    fun `round increments only when the order wraps`() {
        val scheduler = TurnScheduler(
            participants = listOf(actor("a", 20), actor("b", 10)),
        )

        assertEquals("a", scheduler.next()?.name)
        assertEquals(1, scheduler.round)
        scheduler.endTurn()
        assertEquals(1, scheduler.round)

        assertEquals("b", scheduler.next()?.name)
        assertEquals(1, scheduler.round)

        assertEquals("a", scheduler.next()?.name)
        assertEquals(2, scheduler.round)

        val events = scheduler.drainEvents()
        assertEquals(listOf(1, 2), events.filterIsInstance<TurnEvent.RoundStarted>().map { it.round })
        assertEquals(listOf(1), events.filterIsInstance<TurnEvent.RoundEnded>().map { it.round })
    }

    @Test
    fun `inserted interrupts do not increment the round`() {
        val scheduler = TurnScheduler(
            participants = listOf(actor("a", 30), actor("b", 20), actor("c", 10)),
        )

        assertEquals("a", scheduler.next()?.name)
        scheduler.insertNext(pid("c"))
        assertEquals("c", scheduler.next()?.name)
        assertEquals(1, scheduler.round)

        scheduler.endTurn()
        assertEquals("b", scheduler.next()?.name)
        assertEquals(1, scheduler.round)

        val events = scheduler.drainEvents()
        assertEquals(
            listOf("c"),
            events.filterIsInstance<TurnEvent.TurnInserted>().map { it.participant.name },
        )
        assertEquals(listOf(1), events.filterIsInstance<TurnEvent.RoundStarted>().map { it.round })
    }

    @Test
    fun `insertNext can give an already acted participant an interrupt before the wrap`() {
        val scheduler = TurnScheduler(
            participants = listOf(actor("a", 20), actor("b", 10)),
        )

        assertEquals("a", scheduler.next()?.name)
        scheduler.endTurn()
        assertEquals("b", scheduler.next()?.name)
        scheduler.endTurn()

        // Both participants acted, but an interrupt still runs inside round 1.
        scheduler.insertNext(pid("a"))
        assertEquals("a", scheduler.next()?.name)
        assertEquals(1, scheduler.round)
        scheduler.endTurn()

        assertEquals("a", scheduler.next()?.name)
        assertEquals(2, scheduler.round)
    }

    @Test
    fun `delay moves the active participant to the end of the current round`() {
        val scheduler = TurnScheduler(
            participants = listOf(actor("a", 30), actor("b", 20), actor("c", 10)),
        )

        assertEquals("a", scheduler.next()?.name)
        scheduler.delayToEnd()

        assertNull(scheduler.current)
        assertEquals(listOf("b", "c", "a"), scheduler.names())

        assertEquals("b", scheduler.next()?.name)
        scheduler.endTurn()
        assertEquals("c", scheduler.next()?.name)
        scheduler.endTurn()

        assertEquals("a", scheduler.next()?.name)
        assertEquals(1, scheduler.round)
        scheduler.endTurn()

        assertEquals("a", scheduler.next()?.name)
        assertEquals(2, scheduler.round)

        val delayed = scheduler.drainEvents().filterIsInstance<TurnEvent.ParticipantDelayed>()
        assertEquals(listOf("a"), delayed.map { it.participant.name })
    }

    @Test
    fun `skipNextTurn consumes exactly one future turn and wraps when it was the last`() {
        val scheduler = TurnScheduler(
            participants = listOf(actor("a", 20), actor("b", 10)),
        )

        scheduler.skipNextTurn(pid("b"))

        assertEquals("a", scheduler.next()?.name)
        scheduler.endTurn()

        // b's turn starts, is auto-skipped, and the round wraps to a.
        assertEquals("a", scheduler.next()?.name)
        assertEquals(2, scheduler.round)

        val events = scheduler.drainEvents()
        val skipped = events.filterIsInstance<TurnEvent.ParticipantSkipped>().single()
        assertEquals("b", skipped.participant.name)
        assertEquals(SkipReason.SKIP_NEXT_TURN, skipped.reason)
        assertEquals(listOf(1, 2), events.filterIsInstance<TurnEvent.RoundStarted>().map { it.round })
        assertFalse(scheduler.participant(pid("b"))!!.skipNextTurn)
    }

    @Test
    fun `stun skips the configured number of future turns`() {
        val scheduler = TurnScheduler(
            participants = listOf(actor("a", 20), actor("b", 10)),
        )

        scheduler.stun(pid("b"), 2)

        assertEquals("a", scheduler.next()?.name)
        scheduler.endTurn()

        assertEquals("a", scheduler.next()?.name)
        assertEquals(2, scheduler.round)
        scheduler.endTurn()

        assertEquals("a", scheduler.next()?.name)
        assertEquals(3, scheduler.round)
        scheduler.endTurn()

        assertEquals("b", scheduler.next()?.name)
        assertEquals(3, scheduler.round)

        val skips = scheduler.drainEvents()
            .filterIsInstance<TurnEvent.ParticipantSkipped>()
            .filter { it.reason == SkipReason.STUN }
        assertEquals(2, skips.size)
        assertEquals(0, scheduler.participant(pid("b"))!!.stunTurns)
    }

    @Test
    fun `manual skip forfeits the active turn and counts as acted`() {
        val scheduler = TurnScheduler(
            participants = listOf(actor("a", 20), actor("b", 10)),
        )

        assertEquals("a", scheduler.next()?.name)
        scheduler.skip()
        assertNull(scheduler.current)

        assertEquals("b", scheduler.next()?.name)
        assertEquals(1, scheduler.round)

        val skipped = scheduler.drainEvents().filterIsInstance<TurnEvent.ParticipantSkipped>().single()
        assertEquals(SkipReason.MANUAL, skipped.reason)
        assertEquals("a", skipped.participant.name)
    }

    @Test
    fun `removing the active participant finishes its turn first`() {
        val scheduler = TurnScheduler(
            participants = listOf(actor("a", 20), actor("b", 10)),
        )

        assertEquals("a", scheduler.next()?.name)
        scheduler.remove(pid("a"))

        assertNull(scheduler.current)
        assertEquals(listOf("b"), scheduler.names())
        assertFalse(scheduler.ended)

        assertEquals("b", scheduler.next()?.name)

        val events = scheduler.drainEvents()
        val ended = events.filterIsInstance<TurnEvent.TurnEnded>().first()
        assertEquals("a", ended.participant.name)
        assertEquals("a", events.filterIsInstance<TurnEvent.ParticipantRemoved>().single().participant.name)
    }

    @Test
    fun `defeating the last active participant ends the battle`() {
        val scheduler = TurnScheduler(participants = listOf(actor("a", 20)))

        scheduler.next()
        scheduler.defeat(pid("a"))

        assertNull(scheduler.current)
        assertTrue(scheduler.ended)
        assertNull(scheduler.next())

        val events = scheduler.drainEvents()
        assertEquals("a", events.filterIsInstance<TurnEvent.ParticipantDefeated>().single().participant.name)
        assertEquals(
            BattleEndReason.NO_ACTIVE_PARTICIPANTS,
            events.filterIsInstance<TurnEvent.BattleEnded>().single().reason,
        )
    }

    @Test
    fun `empty roster is a no-op and can be populated later`() {
        val scheduler = TurnScheduler()

        assertNull(scheduler.next())
        assertEquals(0, scheduler.round)
        assertFalse(scheduler.started)
        assertFalse(scheduler.ended)
        assertTrue(scheduler.drainEvents().isEmpty())
        assertTrue(scheduler.order.isEmpty())

        scheduler.add(actor("a", 1))
        assertEquals("a", scheduler.next()?.name)
        assertEquals(1, scheduler.round)
    }

    @Test
    fun `single participant starts a new round on every turn`() {
        val scheduler = TurnScheduler(participants = listOf(actor("a", 1)))

        assertEquals("a", scheduler.next()?.name)
        assertEquals(1, scheduler.round)
        scheduler.endTurn()

        assertEquals("a", scheduler.next()?.name)
        assertEquals(2, scheduler.round)
    }

    @Test
    fun `explicit endBattle finishes the active turn and stops scheduling`() {
        val scheduler = TurnScheduler(participants = listOf(actor("a", 1)))

        scheduler.next()
        scheduler.endBattle()

        assertTrue(scheduler.ended)
        assertNull(scheduler.current)
        assertNull(scheduler.next())

        val events = scheduler.drainEvents()
        assertEquals(BattleEndReason.EXPLICIT, events.filterIsInstance<TurnEvent.BattleEnded>().single().reason)
        assertEquals("a", events.filterIsInstance<TurnEvent.TurnEnded>().single().participant.name)
    }

    @Test
    fun `participant added mid-round can act before the wrap`() {
        val scheduler = TurnScheduler(
            participants = listOf(actor("a", 10), actor("b", 5)),
        )

        assertEquals("a", scheduler.next()?.name)
        scheduler.add(actor("c", 100))

        assertEquals("a", scheduler.currentName())
        scheduler.endTurn()
        assertEquals("c", scheduler.next()?.name)
        assertEquals(1, scheduler.round)
    }
}
