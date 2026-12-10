package org.oncraft.card

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import org.oncraft.procgen.ProcgenCollections
import org.oncraft.procgen.SeededRandom

class CardShuffleDrawTest {

    @Test
    fun `shuffleLibrary uses the exact procgen shuffle`() {
        val table = CardTable.create(listOf("p"))
        val ids = table.addNames("p", listOf("a", "b", "c", "d", "e", "f"))

        // Procgen docs: seed 123 shuffles a..f to b,c,f,a,e,d.
        table.shuffleLibrary("p", SeededRandom(123L))

        assertEquals(
            listOf(ids[1], ids[2], ids[5], ids[0], ids[4], ids[3]),
            table.cardsIn("p", ZoneId.LIBRARY).map { it.instanceId },
        )
    }

    @Test
    fun `shuffleLibrary only mutates the library`() {
        val table = CardTable.create(listOf("p"))
        val library = table.addNames("p", listOf("a", "b", "c", "d", "e", "f"))
        val hand = table.addNames("p", listOf("hand"), ZoneId.HAND)
        val discard = table.addNames("p", listOf("discard"), ZoneId.DISCARD)

        table.shuffleLibrary("p", SeededRandom(7L))

        assertEquals(hand, table.cardsIn("p", ZoneId.HAND).map { it.instanceId })
        assertEquals(discard, table.cardsIn("p", ZoneId.DISCARD).map { it.instanceId })
        assertEquals(
            library.sortedBy { it.value },
            table.cardsIn("p", ZoneId.LIBRARY).map { it.instanceId }.sortedBy { it.value },
        )
        assertNotEquals(library, table.cardsIn("p", ZoneId.LIBRARY).map { it.instanceId })
        table.checkInvariants()
    }

    @Test
    fun `draw takes cards from the top in order and appends them to the hand`() {
        val table = CardTable.create(listOf("p"))
        val ids = table.addNames("p", listOf("a", "b", "c", "d"))

        val drawn = table.draw("p", 2)

        assertEquals(listOf(ids[0], ids[1]), drawn)
        assertEquals(listOf(ids[0], ids[1]), table.cardsIn("p", ZoneId.HAND).map { it.instanceId })
        assertEquals(
            listOf(ids[2], ids[3]),
            table.cardsIn("p", ZoneId.LIBRARY).map { it.instanceId },
        )

        val events = table.drainEvents()
        assertEquals(2, events.size)
        assertTrue(events.all { it is CardEvent.CardDrawn })
        assertEquals(1L, events[0].sequence)
        assertEquals(2L, events[1].sequence)
    }

    @Test
    fun `hand limit stops the draw and emits one hand-limit event`() {
        val config = CardTableConfig(
            zones = defaultZoneConfigs().map {
                if (it.zone == ZoneId.HAND) it.copy(maxSize = 2) else it
            },
        )
        val table = CardTable.create(listOf("p"), config)
        val ids = table.addNames("p", listOf("a", "b", "c", "d"))

        val drawn = table.draw("p", 3)

        assertEquals(listOf(ids[0], ids[1]), drawn)
        assertEquals(2, table.cardsIn("p", ZoneId.HAND).size)
        assertEquals(2, table.cardsIn("p", ZoneId.LIBRARY).size)

        val events = table.drainEvents()
        assertEquals(3, events.size)
        assertTrue(events[0] is CardEvent.CardDrawn)
        assertTrue(events[1] is CardEvent.CardDrawn)
        val limit = events[2] as CardEvent.HandLimitExceeded
        assertEquals(2, limit.limit)
        assertEquals(3, limit.requested)
        assertEquals(2, limit.drawn)
    }

    @Test
    fun `empty library with DRAW_NOTHING returns nothing and emits nothing`() {
        val table = CardTable.create(listOf("p"))

        val drawn = table.draw("p", 3)

        assertTrue(drawn.isEmpty())
        assertTrue(table.cardsIn("p", ZoneId.HAND).isEmpty())
        assertTrue(table.drainEvents().isEmpty())
    }

    @Test
    fun `RESHUFFLE_DISCARD is deterministic and emits reshuffle before draws`() {
        val table = CardTable.create(
            listOf("p"),
            CardTableConfig(emptyLibraryBehavior = EmptyLibraryBehavior.RESHUFFLE_DISCARD),
        )
        val ids = table.addNames("p", listOf("a", "b", "c"), ZoneId.DISCARD)
        table.drainEvents()

        val expected = ProcgenCollections.shuffle(
            listOf(ids[0], ids[1], ids[2]),
            SeededRandom(42L),
        )
        val drawn = table.draw("p", 2, SeededRandom(42L))

        assertEquals(expected.take(2), drawn)
        assertEquals(
            expected.drop(2),
            table.cardsIn("p", ZoneId.LIBRARY).map { it.instanceId },
        )

        val events = table.drainEvents()
        assertEquals(3, events.size)
        val reshuffled = events[0] as CardEvent.LibraryReshuffled
        assertEquals(3, reshuffled.count)
        assertEquals(ZoneId.DISCARD, reshuffled.fromZone)
        assertEquals(ZoneId.LIBRARY, reshuffled.toZone)
        assertEquals(listOf(2L, 3L), events.drop(1).map { it.sequence })
        assertTrue(events.drop(1).all { it is CardEvent.CardDrawn })
    }

    @Test
    fun `draw drains the current library before reshuffling the discard pile`() {
        val table = CardTable.create(
            listOf("p"),
            CardTableConfig(emptyLibraryBehavior = EmptyLibraryBehavior.RESHUFFLE_DISCARD),
        )
        val ids = table.addNames("p", listOf("a", "b", "c"))
        table.moveCard(ids[0], ZoneId.DISCARD)
        table.moveCard(ids[1], ZoneId.DISCARD)
        table.drainEvents()

        val expectedReshuffle = ProcgenCollections.shuffle(
            listOf(ids[0], ids[1]),
            SeededRandom(7L),
        )
        val drawn = table.draw("p", 2, SeededRandom(7L))

        assertEquals(listOf(ids[2], expectedReshuffle[0]), drawn)
        assertEquals(
            listOf(expectedReshuffle[1]),
            table.cardsIn("p", ZoneId.LIBRARY).map { it.instanceId },
        )
        val events = table.drainEvents()
        assertEquals(3, events.size)
        assertTrue(events[0] is CardEvent.CardDrawn)
        assertTrue(events[1] is CardEvent.LibraryReshuffled)
        assertTrue(events[2] is CardEvent.CardDrawn)
    }

    @Test
    fun `RESHUFFLE_DISCARD requires the explicit rng before mutating`() {
        val table = CardTable.create(
            listOf("p"),
            CardTableConfig(emptyLibraryBehavior = EmptyLibraryBehavior.RESHUFFLE_DISCARD),
        )
        val ids = table.addNames("p", listOf("a", "b", "c"))
        table.moveCard(ids[0], ZoneId.DISCARD)
        table.moveCard(ids[1], ZoneId.DISCARD)
        table.drainEvents()

        assertCardError(CardErrorCode.RNG_REQUIRED) {
            table.draw("p", 2)
        }

        assertEquals(listOf(ids[2]), table.cardsIn("p", ZoneId.LIBRARY).map { it.instanceId })
        assertTrue(table.cardsIn("p", ZoneId.HAND).isEmpty())
        assertEquals(
            listOf(ids[0], ids[1]),
            table.cardsIn("p", ZoneId.DISCARD).map { it.instanceId },
        )
        assertTrue(table.drainEvents().isEmpty())
    }

    @Test
    fun `empty library and empty discard end a reshuffling draw`() {
        val table = CardTable.create(
            listOf("p"),
            CardTableConfig(emptyLibraryBehavior = EmptyLibraryBehavior.RESHUFFLE_DISCARD),
        )

        val drawn = table.draw("p", 2, SeededRandom(1L))

        assertTrue(drawn.isEmpty())
        assertTrue(table.drainEvents().isEmpty())
    }

    @Test
    fun `mill moves top cards to discard and discard rejects a repeat`() {
        val table = CardTable.create(listOf("p"))
        val ids = table.addNames("p", listOf("a", "b", "c", "d"))

        val milled = table.mill("p", 2)

        assertEquals(listOf(ids[0], ids[1]), milled)
        assertEquals(
            listOf(ids[2], ids[3]),
            table.cardsIn("p", ZoneId.LIBRARY).map { it.instanceId },
        )
        assertEquals(
            listOf(ids[0], ids[1]),
            table.cardsIn("p", ZoneId.DISCARD).map { it.instanceId },
        )
        assertTrue(table.drainEvents().all { it is CardEvent.CardMilled })

        val drawn = table.draw("p", 1)
        table.discard("p", drawn.single())
        assertEquals(
            listOf(ids[0], ids[1], ids[2]),
            table.cardsIn("p", ZoneId.DISCARD).map { it.instanceId },
        )
        assertCardError(CardErrorCode.CARD_ALREADY_IN_ZONE) {
            table.discard("p", ids[0])
        }

        assertEquals(listOf(ids[3]), table.mill("p", 5))
        assertEquals(
            listOf(ids[0], ids[1], ids[2], ids[3]),
            table.cardsIn("p", ZoneId.DISCARD).map { it.instanceId },
        )
        table.checkInvariants()
    }

    @Test
    fun `searchLibrary filters top-first without mutating or emitting`() {
        val table = CardTable.create(listOf("p"))
        val ids = table.addNames("p", listOf("a", "b", "c"))
        table.drainEvents()

        val found = table.searchLibrary("p") { it.name == "b" || it.name == "c" }

        assertEquals(listOf(ids[1], ids[2]), found)
        assertEquals(
            listOf(ids[0], ids[1], ids[2]),
            table.cardsIn("p", ZoneId.LIBRARY).map { it.instanceId },
        )
        assertTrue(table.drainEvents().isEmpty())
    }

    @Test
    fun `negative counts are rejected`() {
        val table = CardTable.create(listOf("p"))
        assertCardError(CardErrorCode.INVALID_COUNT) { table.draw("p", -1) }
        assertCardError(CardErrorCode.INVALID_COUNT) { table.mill("p", -1) }
    }
}
