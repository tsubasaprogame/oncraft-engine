package org.oncraft.card

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CardVisibilityTest {

    private fun visibilityTable(): CardTable {
        val table = CardTable.create(listOf("alice", "bob"))

        val alice = table.addNames(
            "alice",
            listOf("Alice Strike", "Alice Guard", "Alice Library"),
        )
        table.moveCard(alice[0], ZoneId.HAND)
        table.moveCard(alice[1], ZoneId.HAND)
        table.addNames("alice", listOf("Alice Public"), ZoneId.DISCARD)

        val bob = table.addNames(
            "bob",
            listOf("Bob Bluff", "Bob Trap", "Bob Library"),
        )
        table.moveCard(bob[0], ZoneId.HAND)
        table.moveCard(bob[1], ZoneId.HAND)
        table.addNames("bob", listOf("Bob Public"), ZoneId.DISCARD)
        table.drainEvents()

        return table
    }

    @Test
    fun `viewer sees own hand but not opponent hand or either library`() {
        val table = visibilityTable()

        val snapshot = table.snapshot("alice")

        val aliceHand = snapshot.zoneSnapshot("alice", ZoneId.HAND)!!
        assertEquals(2, aliceHand.count)
        assertEquals(2, aliceHand.cards.size)
        assertEquals(0, aliceHand.hiddenCount)
        assertEquals(
            listOf("Alice Strike", "Alice Guard"),
            aliceHand.cards.map { it.name },
        )

        val bobHand = snapshot.zoneSnapshot("bob", ZoneId.HAND)!!
        assertEquals(2, bobHand.count)
        assertEquals(0, bobHand.cards.size)
        assertEquals(2, bobHand.hiddenCount)

        val aliceLibrary = snapshot.zoneSnapshot("alice", ZoneId.LIBRARY)!!
        assertEquals(1, aliceLibrary.count)
        assertEquals(0, aliceLibrary.cards.size)
        assertEquals(1, aliceLibrary.hiddenCount)

        val bobLibrary = snapshot.zoneSnapshot("bob", ZoneId.LIBRARY)!!
        assertEquals(1, bobLibrary.count)
        assertEquals(0, bobLibrary.cards.size)
        assertEquals(1, bobLibrary.hiddenCount)

        assertEquals(
            listOf("Alice Public"),
            snapshot.zoneSnapshot("alice", ZoneId.DISCARD)!!.cards.map { it.name },
        )
        assertEquals(
            listOf("Bob Public"),
            snapshot.zoneSnapshot("bob", ZoneId.DISCARD)!!.cards.map { it.name },
        )
    }

    @Test
    fun `spectator sees public zones only`() {
        val table = visibilityTable()
        val snapshot = table.snapshot(null)

        assertEquals(0, snapshot.zoneSnapshot("alice", ZoneId.HAND)!!.cards.size)
        assertEquals(2, snapshot.zoneSnapshot("alice", ZoneId.HAND)!!.hiddenCount)
        assertEquals(0, snapshot.zoneSnapshot("bob", ZoneId.HAND)!!.cards.size)
        assertEquals(1, snapshot.zoneSnapshot("alice", ZoneId.DISCARD)!!.cards.size)
        assertEquals(1, snapshot.zoneSnapshot("bob", ZoneId.DISCARD)!!.cards.size)
    }

    @Test
    fun `debug snapshot sees every card`() {
        val table = visibilityTable()
        val snapshot = table.debugSnapshot()

        assertTrue(snapshot.debug)
        assertEquals(8, snapshot.players.sumOf { player -> player.zones.sumOf { it.cards.size } })
        snapshot.players.forEach { player ->
            player.zones.forEach { zone ->
                assertEquals(0, zone.hiddenCount, "${player.player}/${zone.zone}")
                assertEquals(zone.count, zone.cards.size, "${player.player}/${zone.zone}")
            }
        }
    }

    @Test
    fun `hidden information does not leak through toText`() {
        val table = visibilityTable()
        val text = table.snapshot("alice").toText()

        assertTrue(text.contains("Alice Strike"))
        assertTrue(text.contains("Alice Public"))
        assertTrue(text.contains("Bob Public"))
        assertFalse(text.contains("Bob Bluff"))
        assertFalse(text.contains("Bob Trap"))
        assertFalse(text.contains("Bob Library"))
        assertTrue(text.contains("hidden=2") || text.contains("hidden=1"))
    }

    @Test
    fun `unknown viewer is rejected`() {
        val table = visibilityTable()
        assertCardError(CardErrorCode.UNKNOWN_PLAYER) {
            table.snapshot("carol")
        }
    }

    @Test
    fun `reveal exposes a hidden hand card to opponents`() {
        val table = visibilityTable()
        val bobHandCards = table.cardsIn("bob", ZoneId.HAND)
        val revealedId = bobHandCards.first().instanceId

        assertTrue(table.reveal(revealedId))

        val bobHand = table.snapshot("alice").zoneSnapshot("bob", ZoneId.HAND)!!
        assertEquals(2, bobHand.count)
        assertEquals(1, bobHand.cards.size)
        assertEquals(1, bobHand.hiddenCount)
        assertEquals("Bob Bluff", bobHand.cards.single().name)
        assertTrue(bobHand.cards.single().revealed)

        val event = table.drainEvents().single()
        assertTrue(event is CardEvent.CardRevealed)
        assertEquals(revealedId, (event as CardEvent.CardRevealed).instanceId)
    }

    @Test
    fun `face-down public cards are visible only to their owner and debug snapshots`() {
        val table = visibilityTable()
        val definition = definition("Hidden Play")
        val deck = CardDeck.ofInstances(
            instances = listOf(
                CardInstance(
                    instanceId = CardInstanceId(1000L),
                    definitionId = definition.definitionId,
                    owner = "alice",
                    faceDown = true,
                ),
            ),
            definitions = listOf(definition),
        )
        table.addDeck("alice", deck, ZoneId.PLAY)

        val aliceView = table.snapshot("alice").zoneSnapshot("alice", ZoneId.PLAY)!!
        assertEquals(1, aliceView.cards.size)
        assertTrue(aliceView.cards.single().faceDown)

        val bobView = table.snapshot("bob").zoneSnapshot("alice", ZoneId.PLAY)!!
        assertEquals(1, bobView.count)
        assertEquals(0, bobView.cards.size)
        assertEquals(1, bobView.hiddenCount)

        assertEquals(1, table.debugSnapshot().zoneSnapshot("alice", ZoneId.PLAY)!!.cards.size)

        assertTrue(table.reveal(CardInstanceId(1000L)))
        assertEquals(
            1,
            table.snapshot("bob").zoneSnapshot("alice", ZoneId.PLAY)!!.cards.size,
        )
    }

    @Test
    fun `toText has stable formatting for an empty table`() {
        val snapshot = CardTable.create(listOf("alice")).snapshot(null)

        val expected = "CardTableSnapshot(viewer=spectator, debug=false)\n" +
            "  alice\n" +
            "    LIBRARY[0] visibility=HIDDEN maxSize=none cards: none\n" +
            "    HAND[0] visibility=OWNER_ONLY maxSize=none cards: none\n" +
            "    DISCARD[0] visibility=PUBLIC maxSize=none cards: none\n" +
            "    EXILE[0] visibility=PUBLIC maxSize=none cards: none\n" +
            "    PLAY[0] visibility=PUBLIC maxSize=none cards: none\n"

        assertEquals(expected, snapshot.toText())
    }
}
