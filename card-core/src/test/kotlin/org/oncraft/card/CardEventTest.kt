package org.oncraft.card

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.oncraft.procgen.SeededRandom

class CardEventTest {

    @Test
    fun `event sequences increase and survive drain`() {
        val table = CardTable.create(listOf("p"))
        val ids = table.addNames("p", listOf("a", "b", "c"))
        assertTrue(table.drainEvents().isEmpty())
        assertEquals(0L, table.lastEventSequence)

        table.shuffleLibrary("p", SeededRandom(123L))
        val shuffled = table.drainEvents().single()
        assertTrue(shuffled is CardEvent.LibraryShuffled)
        assertEquals(1L, shuffled.sequence)
        assertEquals("p", shuffled.player)
        assertEquals(3, (shuffled as CardEvent.LibraryShuffled).count)
        assertEquals(1L, table.lastEventSequence)

        val drawn = table.draw("p", 1)
        val drawEvent = table.drainEvents().single() as CardEvent.CardDrawn
        assertEquals(2L, drawEvent.sequence)
        assertEquals(drawn.single(), drawEvent.instanceId)
        assertEquals(ZoneId.LIBRARY, drawEvent.fromZone)
        assertEquals(ZoneId.HAND, drawEvent.toZone)
        assertEquals(2L, table.lastEventSequence)

        val milled = table.mill("p", 1)
        assertEquals(1, table.peekEvents().size)
        val millEvent = table.drainEvents().single() as CardEvent.CardMilled
        assertEquals(3L, millEvent.sequence)
        assertEquals(milled.single(), millEvent.instanceId)
        assertEquals(ZoneId.LIBRARY, millEvent.fromZone)
        assertEquals(ZoneId.DISCARD, millEvent.toZone)
        assertTrue(table.peekEvents().isEmpty())

        table.moveCard(ids[0], ZoneId.PLAY)
        val moveEvent = table.drainEvents().single() as CardEvent.CardMoved
        assertEquals(4L, moveEvent.sequence)
    }

    @Test
    fun `draw events match returned cards in order`() {
        val table = CardTable.create(listOf("p"))
        val ids = table.addNames("p", listOf("a", "b", "c"))

        val drawn = table.draw("p", 2)

        val events = table.drainEvents().map { it as CardEvent.CardDrawn }
        assertEquals(listOf(ids[0], ids[1]), events.map { it.instanceId })
        assertEquals(listOf(1L, 2L), events.map { it.sequence })
    }

    @Test
    fun `discard and reveal events identify the player and zone`() {
        val table = CardTable.create(listOf("p"))
        val ids = table.addNames("p", listOf("a"))
        table.draw("p", 1)
        table.drainEvents()

        table.discard("p", ids.single())
        val discarded = table.drainEvents().single() as CardEvent.CardDiscarded
        assertEquals("p", discarded.player)
        assertEquals(ZoneId.HAND, discarded.fromZone)
        assertEquals(ZoneId.DISCARD, discarded.toZone)

        table.reveal(ids.single())
        val revealed = table.drainEvents().single() as CardEvent.CardRevealed
        assertEquals("p", revealed.player)
        assertEquals(ZoneId.DISCARD, revealed.zone)
    }
}
