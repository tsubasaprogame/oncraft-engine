package org.oncraft.turn

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TurnDeterminismTest {

    @Test
    fun `same operations produce the same snapshot and events`() {
        val first = runScript()
        val second = runScript()

        assertEquals(first.first, second.first)
        assertEquals(first.second, second.second)
        assertTrue(first.second.isNotEmpty())
    }

    @Test
    fun `event sequences are strictly increasing and drain is FIFO`() {
        val (_, events) = runScript()

        assertEquals(
            (1L..events.size.toLong()).toList(),
            events.map { it.sequence },
        )
        val firstEvent = events.first()
        assertTrue(firstEvent is TurnEvent.RoundStarted)
    }

    @Test
    fun `draining events does not change scheduler state or rewind sequences`() {
        val scheduler = TurnScheduler(
            participants = listOf(actor("a", 10), actor("b", 5)),
        )
        scheduler.next()
        val before = scheduler.snapshot()
        val events = scheduler.drainEvents()

        assertEquals(before, scheduler.snapshot())
        assertTrue(scheduler.drainEvents().isEmpty())

        scheduler.endTurn()
        scheduler.next()
        val later = scheduler.drainEvents()
        assertEquals(events.last().sequence + 1, later.first().sequence)
    }

    @Test
    fun `snapshot text lists round current phase order and participant state`() {
        val scheduler = TurnScheduler(
            participants = listOf(
                actor("a", 20, team = "red", actionPoints = 2),
                actor("b", 10, team = "blue"),
            ),
        )
        scheduler.addEffect(pid("a"), StatusEffect("focus", 3, EffectTiming.ON_TURN_START))
        scheduler.next()

        val text = scheduler.snapshot().toText()
        assertTrue(text.contains("round=1"))
        assertTrue(text.contains("current=a"))
        assertTrue(text.contains("phase=START"))
        assertTrue(text.contains("order: a b"))
        assertTrue(text.contains("a initiative=20 team=red ap=2/2"))
        assertTrue(text.contains("effects=focus:2@ON_TURN_START"))
        assertTrue(text.contains("b initiative=10 team=blue ap=1/1"))
    }

    private fun runScript(): Pair<TurnSnapshot, List<TurnEvent>> {
        val a = pid("a")
        val b = pid("b")
        val c = pid("c")

        val scheduler = TurnScheduler(
            config = TurnSchedulerConfig(TurnOrderMode.SIDE_ALTERNATION),
            participants = listOf(
                actor("a", 30, team = "red", actionPoints = 2),
                actor("b", 20, team = "blue"),
                actor("c", 10, team = "red"),
            ),
        )
        scheduler.addEffect(a, StatusEffect("focus", 2, EffectTiming.ON_TURN_START))

        scheduler.next()
        scheduler.setInitiative(c, 40)
        scheduler.insertNext(b)

        scheduler.advancePhase()
        scheduler.spendActionPoints(1)
        scheduler.advancePhase()
        scheduler.endTurn()

        scheduler.next()
        scheduler.advancePhase()
        scheduler.spendActionPoints(1)
        scheduler.advancePhase()
        scheduler.endTurn()

        scheduler.next()
        scheduler.endTurn()

        scheduler.next()
        scheduler.stun(a, 1)
        scheduler.delay()
        scheduler.next()
        scheduler.endTurn()

        scheduler.next()
        scheduler.endTurn()

        scheduler.next()
        scheduler.endTurn()
        scheduler.next()

        return scheduler.snapshot() to scheduler.drainEvents()
    }
}
