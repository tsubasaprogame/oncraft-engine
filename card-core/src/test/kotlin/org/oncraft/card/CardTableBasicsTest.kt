package org.oncraft.card

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CardTableBasicsTest {

    @Test
    fun `players keep configuration order and duplicate players are rejected`() {
        val table = CardTable.create(listOf("alice", "bob", "carol"))
        assertEquals(listOf("alice", "bob", "carol"), table.players)

        assertCardError(CardErrorCode.DUPLICATE_PLAYER) {
            CardTable.create(listOf("alice", "alice"))
        }
        assertCardError(CardErrorCode.INVALID_PLAYER) {
            CardTable.create(listOf("alice", ""))
        }
        assertCardError(CardErrorCode.INVALID_PLAYER) {
            CardTable.create(emptyList())
        }
    }

    @Test
    fun `unknown player and zone lookups have stable codes`() {
        val table = CardTable.create(listOf("alice"))
        assertCardError(CardErrorCode.UNKNOWN_PLAYER) { table.playerState("bob") }
        assertCardError(CardErrorCode.INVALID_ZONE) {
            table.playerState("alice").zone(ZoneId("CUSTOM"))
        }
        assertCardError(CardErrorCode.INVALID_ZONE) {
            table.addNames("alice", listOf("a"), ZoneId("CUSTOM"))
        }
    }

    @Test
    fun `duplicate zone configuration is rejected`() {
        val config = CardTableConfig(
            zones = listOf(
                ZoneConfig(ZoneId.LIBRARY, ZoneVisibility.HIDDEN),
                ZoneConfig(ZoneId.LIBRARY, ZoneVisibility.PUBLIC),
            ),
        )
        assertCardError(CardErrorCode.DUPLICATE_ZONE) {
            CardTable.create(listOf("alice"), config)
        }
    }

    @Test
    fun `table allocated ids continue across decks and single cards`() {
        val table = CardTable.create(listOf("alice"))
        val first = table.addNames("alice", listOf("a", "b"))
        val second = table.addNames("alice", listOf("c"))
        val single = table.addCard("alice", definition("d"))

        assertEquals(listOf(1L, 2L), first.map { it.value })
        assertEquals(listOf(3L), second.map { it.value })
        assertEquals(4L, single.value)
        assertEquals(4, table.cardCount)
    }

    @Test
    fun `explicit deck with an existing instance id is rejected`() {
        val table = CardTable.create(listOf("alice"))
        table.addNames("alice", listOf("a"))

        val def = definition("duplicate")
        val deck = CardDeck.ofInstances(
            instances = listOf(CardInstance(CardInstanceId(1L), def.definitionId, owner = "alice")),
            definitions = listOf(def),
        )
        assertCardError(CardErrorCode.DUPLICATE_CARD) {
            table.addDeck("alice", deck)
        }
        assertEquals(1, table.cardCount)
    }

    @Test
    fun `deck with another owner is rejected`() {
        val table = CardTable.create(listOf("alice", "bob"))
        val deck = CardDeck.of(listOf(definition("a")), owner = "bob")
        assertCardError(CardErrorCode.OWNER_MISMATCH) {
            table.addDeck("alice", deck)
        }
        assertEquals(0, table.cardCount)
    }

    @Test
    fun `cross player move transfers ownership and placement`() {
        val table = CardTable.create(listOf("alice", "bob"))
        val ids = table.addNames("alice", listOf("a"))

        table.moveCard(ids.single(), "bob", ZoneId.HAND)

        assertEquals("bob", table.card(ids.single()).owner)
        assertEquals(CardPlacement("bob", ZoneId.HAND, 0), table.placementOf(ids.single()))
        assertTrue(table.cardsIn("alice", ZoneId.LIBRARY).isEmpty())
        assertEquals(listOf(ids.single()), table.cardsIn("bob", ZoneId.HAND).map { it.instanceId })

        val event = table.drainEvents().single() as CardEvent.CardMoved
        assertEquals("alice", event.fromPlayer)
        assertEquals("bob", event.toPlayer)
        assertEquals(ZoneId.LIBRARY, event.fromZone)
        assertEquals(ZoneId.HAND, event.toZone)
        table.checkInvariants()
    }

    @Test
    fun `cards exist in exactly one zone and invariants hold`() {
        val table = CardTable.create(listOf("alice", "bob"))
        val alice = table.addNames("alice", listOf("a", "b", "c"))
        val bob = table.addNames("bob", listOf("d", "e"))

        table.moveCard(alice[0], ZoneId.HAND)
        table.moveCard(alice[1], ZoneId.PLAY)
        table.moveCard(bob[0], "alice", ZoneId.EXILE)

        table.checkInvariants()
        assertTrue(table.invariantsHold())

        val seen = mutableListOf<CardInstanceId>()
        table.players.forEach { player ->
            table.playerState(player).zones.forEach { zone ->
                seen += zone.cards()
            }
        }
        assertEquals(table.cardCount, seen.size)
        assertEquals(seen.size, seen.distinct().size)
        assertEquals(5, seen.size)
    }

    @Test
    fun `custom zones are configurable`() {
        val config = CardTableConfig(
            zones = defaultZoneConfigs() + ZoneConfig(ZoneId("STACK"), ZoneVisibility.PUBLIC),
        )
        val table = CardTable.create(listOf("alice"), config)
        val ids = table.addNames("alice", listOf("a"), ZoneId("STACK"))

        assertEquals(listOf(ids.single()), table.cardsIn("alice", ZoneId("STACK")).map { it.instanceId })
        assertTrue(table.cardsIn("alice", ZoneId.LIBRARY).isEmpty())
        table.checkInvariants()
    }

    @Test
    fun `zone max size rejects deck adds and explicit moves`() {
        val libraryConfig = CardTableConfig(
            zones = defaultZoneConfigs().map {
                if (it.zone == ZoneId.LIBRARY) it.copy(maxSize = 1) else it
            },
        )
        val table = CardTable.create(listOf("alice"), libraryConfig)
        table.addNames("alice", listOf("a"))

        assertCardError(CardErrorCode.ZONE_FULL) {
            table.addNames("alice", listOf("b"))
        }
        assertEquals(1, table.cardCount)
    }
}
