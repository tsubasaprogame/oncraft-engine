package org.oncraft.turn

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TurnPhaseTest {

    @Test
    fun `phases advance explicitly from START through ACTION to END`() {
        val scheduler = TurnScheduler(
            participants = listOf(actor("a", 10, actionPoints = 2)),
        )

        scheduler.next()
        assertEquals(TurnPhase.START, scheduler.phase)
        assertEquals(2, scheduler.actionPoints)

        scheduler.advancePhase()
        assertEquals(TurnPhase.ACTION, scheduler.phase)
        assertEquals(1, scheduler.spendActionPoints(1))
        assertEquals(1, scheduler.actionPoints)

        scheduler.advancePhase()
        assertEquals(TurnPhase.END, scheduler.phase)
        scheduler.endTurn()

        assertNull(scheduler.current)
        assertNull(scheduler.phase)

        val changes = scheduler.drainEvents().filterIsInstance<TurnEvent.PhaseChanged>()
        assertEquals(
            listOf(TurnPhase.START to TurnPhase.ACTION, TurnPhase.ACTION to TurnPhase.END),
            changes.map { it.from to it.to },
        )
    }

    @Test
    fun `endTurn from START moves directly to END and ticks end-of-turn effects`() {
        val scheduler = TurnScheduler(participants = listOf(actor("a", 10)))
        scheduler.addEffect(pid("a"), StatusEffect("guard", 1, EffectTiming.ON_TURN_END))

        scheduler.next()
        assertEquals(1, scheduler.effects(pid("a")).size)

        scheduler.endTurn()

        assertTrue(scheduler.effects(pid("a")).isEmpty())
        val changes = scheduler.drainEvents().filterIsInstance<TurnEvent.PhaseChanged>()
        assertEquals(listOf(TurnPhase.START to TurnPhase.END), changes.map { it.from to it.to })
    }

    @Test
    fun `action points refresh at round start and at turn start`() {
        val scheduler = TurnScheduler(
            participants = listOf(
                actor("a", 20, actionPoints = 2),
                actor("b", 10, actionPoints = 1),
            ),
        )

        assertEquals("a", scheduler.next()?.name)
        scheduler.advancePhase()
        scheduler.spendActionPoints(2)
        assertEquals(0, scheduler.actionPoints)
        scheduler.advancePhase()
        scheduler.endTurn()

        assertEquals("b", scheduler.next()?.name)
        assertEquals(1, scheduler.actionPoints)
        scheduler.advancePhase()
        scheduler.spendActionPoints(1)
        scheduler.advancePhase()
        scheduler.endTurn()

        assertEquals("a", scheduler.next()?.name)
        assertEquals(2, scheduler.round)
        assertEquals(2, scheduler.actionPoints)
    }

    @Test
    fun `action point spending is guarded by phase cost and budget`() {
        val scheduler = TurnScheduler(
            participants = listOf(actor("a", 10, actionPoints = 1)),
        )
        scheduler.next()

        assertFailsWith<IllegalStateException> { scheduler.spendActionPoints(1) }

        scheduler.advancePhase()
        assertFailsWith<IllegalArgumentException> { scheduler.spendActionPoints(2) }
        assertFailsWith<IllegalArgumentException> { scheduler.spendActionPoints(-1) }
        assertEquals(1, scheduler.spendActionPoints(0))

        scheduler.advancePhase()
        assertFailsWith<IllegalStateException> { scheduler.spendActionPoints(0) }
    }

    @Test
    fun `a zero action budget allows only free actions`() {
        val scheduler = TurnScheduler(
            participants = listOf(actor("a", 10, actionPoints = 0)),
        )
        scheduler.next()
        scheduler.advancePhase()

        assertEquals(0, scheduler.spendActionPoints(0))
        assertFailsWith<IllegalArgumentException> { scheduler.spendActionPoints(1) }
    }

    @Test
    fun `phase and turn guards reject invalid calls`() {
        val scheduler = TurnScheduler(participants = listOf(actor("a", 10)))

        assertFailsWith<IllegalStateException> { scheduler.advancePhase() }
        assertFailsWith<IllegalStateException> { scheduler.endTurn() }
        assertFailsWith<IllegalStateException> { scheduler.skip() }
        assertFailsWith<IllegalStateException> { scheduler.delay() }

        scheduler.next()
        scheduler.advancePhase()
        scheduler.advancePhase()
        assertEquals(TurnPhase.END, scheduler.phase)
        assertFailsWith<IllegalStateException> { scheduler.advancePhase() }
        assertFailsWith<IllegalStateException> { scheduler.skip() }

        scheduler.endTurn()
        assertTrue(scheduler.started)
        assertFailsWith<IllegalStateException> { scheduler.endTurn() }
    }
}
