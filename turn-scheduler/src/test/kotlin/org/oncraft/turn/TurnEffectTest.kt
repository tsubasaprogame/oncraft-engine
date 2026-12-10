package org.oncraft.turn

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TurnEffectTest {

    @Test
    fun `ON_TURN_START ticks at turn start and expires after its last turn`() {
        val scheduler = TurnScheduler(participants = listOf(actor("a", 10)))
        scheduler.addEffect(pid("a"), StatusEffect("poison", 2, EffectTiming.ON_TURN_START))

        scheduler.next()
        assertEquals(listOf(1), scheduler.effects(pid("a")).map { it.remainingTurns })
        assertEquals(
            listOf(1),
            scheduler.drainEvents().filterIsInstance<TurnEvent.EffectTicked>().map { it.remainingTurns },
        )

        scheduler.endTurn()
        scheduler.next()

        val events = scheduler.drainEvents()
        assertEquals(
            listOf(0),
            events.filterIsInstance<TurnEvent.EffectTicked>().map { it.remainingTurns },
        )
        assertEquals(
            listOf("poison"),
            events.filterIsInstance<TurnEvent.EffectExpired>().map { it.effectId },
        )
        assertTrue(scheduler.effects(pid("a")).isEmpty())
    }

    @Test
    fun `ON_TURN_END ticks only when the turn enters END`() {
        val scheduler = TurnScheduler(participants = listOf(actor("a", 10)))
        scheduler.addEffect(pid("a"), StatusEffect("guard", 1, EffectTiming.ON_TURN_END))

        scheduler.next()
        assertEquals(1, scheduler.effects(pid("a")).size)

        scheduler.advancePhase()
        assertEquals(1, scheduler.effects(pid("a")).size)

        scheduler.endTurn()
        assertTrue(scheduler.effects(pid("a")).isEmpty())
        assertTrue(
            scheduler.drainEvents()
                .filterIsInstance<TurnEvent.EffectExpired>()
                .any { it.effectId == "guard" && it.timing == EffectTiming.ON_TURN_END },
        )
    }

    @Test
    fun `round effects tick in stable participant order at round boundaries`() {
        val scheduler = TurnScheduler(
            participants = listOf(actor("a", 20), actor("b", 10)),
        )
        scheduler.addEffect(pid("a"), StatusEffect("a-burn", 1, EffectTiming.ON_ROUND_END))
        scheduler.addEffect(pid("a"), StatusEffect("watcher", 1, EffectTiming.ON_ROUND_START))
        scheduler.addEffect(pid("b"), StatusEffect("b-burn", 2, EffectTiming.ON_ROUND_END))

        // Round 1 starts: a's ON_ROUND_START effect expires before a's first turn.
        scheduler.next()
        val startEvents = scheduler.drainEvents()
        assertTrue(
            startEvents.filterIsInstance<TurnEvent.EffectExpired>()
                .any { it.effectId == "watcher" && it.participant.name == "a" },
        )
        assertTrue(scheduler.effects(pid("a")).none { it.id == "watcher" })

        scheduler.endTurn()
        scheduler.next()
        scheduler.endTurn()

        // The next call wraps the round: end-of-round effects tick in a, b order.
        scheduler.next()
        val wrapEvents = scheduler.drainEvents()
        assertEquals(listOf(1), wrapEvents.filterIsInstance<TurnEvent.RoundEnded>().map { it.round })
        assertEquals(
            listOf("a-burn", "b-burn"),
            wrapEvents.filterIsInstance<TurnEvent.EffectTicked>().map { it.effectId },
        )
        assertEquals(
            listOf(0, 1),
            wrapEvents.filterIsInstance<TurnEvent.EffectTicked>().map { it.remainingTurns },
        )
        assertEquals(
            listOf("a-burn"),
            wrapEvents.filterIsInstance<TurnEvent.EffectExpired>().map { it.effectId },
        )
        assertTrue(scheduler.effects(pid("a")).none { it.id == "a-burn" })
        assertEquals(listOf(1), scheduler.effects(pid("b")).map { it.remainingTurns })
    }

    @Test
    fun `effects still tick on an auto-skipped turn`() {
        val scheduler = TurnScheduler(participants = listOf(actor("a", 10)))
        scheduler.addEffect(pid("a"), StatusEffect("focus", 1, EffectTiming.ON_TURN_START))
        scheduler.stun(pid("a"), 1)

        // The stunned turn starts, ticks focus, is skipped, and the solo round wraps to round 2.
        assertEquals("a", scheduler.next()?.name)
        assertEquals(2, scheduler.round)
        assertTrue(scheduler.effects(pid("a")).isEmpty())

        val events = scheduler.drainEvents()
        assertEquals(SkipReason.STUN, events.filterIsInstance<TurnEvent.ParticipantSkipped>().single().reason)
        assertTrue(events.any { it is TurnEvent.EffectExpired && it.effectId == "focus" })
        assertEquals(listOf(1, 2), events.filterIsInstance<TurnEvent.RoundStarted>().map { it.round })
    }

    @Test
    fun `multiple effects on the same timing tick in effect-id order`() {
        val scheduler = TurnScheduler(participants = listOf(actor("a", 10)))
        scheduler.addEffect(pid("a"), StatusEffect("b", 2, EffectTiming.ON_TURN_START))
        scheduler.addEffect(pid("a"), StatusEffect("a", 2, EffectTiming.ON_TURN_START))

        scheduler.next()

        assertEquals(
            listOf("a", "b"),
            scheduler.drainEvents().filterIsInstance<TurnEvent.EffectTicked>().map { it.effectId },
        )
    }

    @Test
    fun `removing an effect is immediate and reports whether it existed`() {
        val scheduler = TurnScheduler(participants = listOf(actor("a", 10)))
        scheduler.addEffect(pid("a"), StatusEffect("poison", 3, EffectTiming.ON_TURN_START))

        assertTrue(scheduler.removeEffect(pid("a"), "poison"))
        assertFalse(scheduler.removeEffect(pid("a"), "poison"))
        assertTrue(scheduler.effects(pid("a")).isEmpty())
    }
}
