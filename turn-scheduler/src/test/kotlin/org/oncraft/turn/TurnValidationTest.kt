package org.oncraft.turn

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class TurnValidationTest {

    @Test
    fun `participant team and effect ids reject invalid names`() {
        assertFailsWith<IllegalArgumentException> { ParticipantId("") }
        assertFailsWith<IllegalArgumentException> { ParticipantId(" floor ") }
        assertFailsWith<IllegalArgumentException> { ParticipantId("bad\tid") }
        assertFailsWith<IllegalArgumentException> { TeamId(" ") }
        assertFailsWith<IllegalArgumentException> { StatusEffect("", 1, EffectTiming.ON_TURN_START) }
        assertFailsWith<IllegalArgumentException> {
            StatusEffect("x", 0, EffectTiming.ON_TURN_START)
        }
    }

    @Test
    fun `participant action points must be non-negative`() {
        assertFailsWith<IllegalArgumentException> {
            TurnParticipant(pid("a"), initiative = 1, actionPoints = -1)
        }
    }

    @Test
    fun `duplicate participants are rejected in the constructor and in add`() {
        assertFailsWith<IllegalArgumentException> {
            TurnScheduler(participants = listOf(actor("a", 1), actor("a", 2)))
        }

        val scheduler = TurnScheduler(participants = listOf(actor("a", 1)))
        assertFailsWith<IllegalArgumentException> { scheduler.add(actor("a", 2)) }
    }

    @Test
    fun `unknown participants are rejected`() {
        val scheduler = TurnScheduler(participants = listOf(actor("a", 1)))

        assertFailsWith<IllegalArgumentException> { scheduler.remove(pid("x")) }
        assertFailsWith<IllegalArgumentException> { scheduler.defeat(pid("x")) }
        assertFailsWith<IllegalArgumentException> { scheduler.setInitiative(pid("x"), 1) }
        assertFailsWith<IllegalArgumentException> { scheduler.addEffect(pid("x"), StatusEffect("e", 1, EffectTiming.ON_TURN_START)) }
        assertFailsWith<IllegalArgumentException> { scheduler.removeEffect(pid("x"), "e") }
        assertFailsWith<IllegalArgumentException> { scheduler.effects(pid("x")) }
        assertFailsWith<IllegalArgumentException> { scheduler.skipNextTurn(pid("x")) }
        assertFailsWith<IllegalArgumentException> { scheduler.stun(pid("x"), 1) }
    }

    @Test
    fun `stun and skip primitives validate their target and arguments`() {
        val scheduler = TurnScheduler(participants = listOf(actor("a", 1)))
        assertFailsWith<IllegalArgumentException> { scheduler.stun(pid("a"), -1) }

        scheduler.defeat(pid("a"))
        assertFailsWith<IllegalArgumentException> { scheduler.stun(pid("a"), 1) }
        assertFailsWith<IllegalArgumentException> { scheduler.skipNextTurn(pid("a")) }
    }

    @Test
    fun `interrupts require a started battle and an active target`() {
        val scheduler = TurnScheduler(participants = listOf(actor("a", 1), actor("b", 2)))
        assertFailsWith<IllegalStateException> { scheduler.insertNext(pid("a")) }

        scheduler.next()
        assertFailsWith<IllegalArgumentException> { scheduler.insertNext(pid("x")) }

        scheduler.defeat(pid("b"))
        assertFailsWith<IllegalArgumentException> { scheduler.insertNext(pid("b")) }
    }

    @Test
    fun `adding after the battle ended is rejected`() {
        val scheduler = TurnScheduler(participants = listOf(actor("a", 1)))
        scheduler.endBattle()

        assertFailsWith<IllegalStateException> { scheduler.add(actor("b", 1)) }
    }

    @Test
    fun `delay rejects acted defeated and already delayed participants`() {
        val scheduler = TurnScheduler(
            participants = listOf(actor("a", 20), actor("b", 10), actor("c", 5)),
        )

        scheduler.next()
        scheduler.endTurn()
        assertFailsWith<IllegalStateException> { scheduler.delay(pid("a")) }

        scheduler.delay(pid("b"))
        assertFailsWith<IllegalStateException> { scheduler.delay(pid("b")) }

        scheduler.defeat(pid("c"))
        assertFailsWith<IllegalArgumentException> { scheduler.delay(pid("c")) }
    }

    @Test
    fun `duplicate effect ids per participant are rejected`() {
        val scheduler = TurnScheduler(participants = listOf(actor("a", 1)))
        scheduler.addEffect(pid("a"), StatusEffect("poison", 1, EffectTiming.ON_TURN_START))

        assertFailsWith<IllegalArgumentException> {
            scheduler.addEffect(pid("a"), StatusEffect("poison", 2, EffectTiming.ON_TURN_END))
        }
    }

    @Test
    fun `defeat is idempotent and emits a single event`() {
        val scheduler = TurnScheduler(participants = listOf(actor("a", 1), actor("b", 2)))

        scheduler.defeat(pid("a"))
        scheduler.defeat(pid("a"))

        assertEquals(
            1,
            scheduler.drainEvents().filterIsInstance<TurnEvent.ParticipantDefeated>().size,
        )
        assertTrue(scheduler.participant(pid("a"))!!.defeated)
    }

    @Test
    fun `all initially defeated participants never start a battle`() {
        val scheduler = TurnScheduler(
            participants = listOf(actor("a", 1, defeated = true)),
        )

        assertEquals(0, scheduler.round)
        assertTrue(scheduler.order.isEmpty())
        assertEquals(null, scheduler.next())
        assertEquals(0, scheduler.round)
        assertTrue(scheduler.drainEvents().isEmpty())
    }
}
