package org.oncraft.card

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CardDeckTest {

    @Test
    fun `deck assigns deterministic sequential instance ids in input order`() {
        val deck = CardDeck.of(
            definitions = listOf(definition("strike"), definition("guard"), definition("strike")),
            policy = DuplicatePolicy.ALLOW_COPIES,
        )

        assertEquals(listOf(1L, 2L, 3L), deck.instances.map { it.instanceId.value })
        assertEquals(
            listOf("strike", "guard", "strike"),
            deck.instances.map { it.definitionId.name },
        )

        val repeated = CardDeck.of(
            definitions = listOf(definition("strike"), definition("guard"), definition("strike")),
            policy = DuplicatePolicy.ALLOW_COPIES,
        )
        assertEquals(deck.instances, repeated.instances)
    }

    @Test
    fun `first instance id is configurable`() {
        val deck = CardDeck.of(
            definitions = listOf(definition("a"), definition("b")),
            firstInstanceId = 100L,
        )
        assertEquals(listOf(100L, 101L), deck.instances.map { it.instanceId.value })
    }

    @Test
    fun `duplicate definition policy is configurable`() {
        val definitions = listOf(definition("a"), definition("a"))

        val allowed = CardDeck.of(definitions, DuplicatePolicy.ALLOW_COPIES)
        assertEquals(2, allowed.size)
        assertEquals(listOf(1L, 2L), allowed.instances.map { it.instanceId.value })

        assertCardError(CardErrorCode.DUPLICATE_DEFINITION) {
            CardDeck.of(definitions, DuplicatePolicy.REJECT_COPIES)
        }
    }

    @Test
    fun `same definition id with a different body is rejected`() {
        val first = definition("a")
        val second = first.copy(name = "a different card")

        assertCardError(CardErrorCode.INCONSISTENT_DEFINITION) {
            CardDeck.of(listOf(first, second), DuplicatePolicy.ALLOW_COPIES)
        }
    }

    @Test
    fun `explicit instances must have unique ids`() {
        val def = definition("a")
        val instances = listOf(
            CardInstance(CardInstanceId(1L), def.definitionId),
            CardInstance(CardInstanceId(1L), def.definitionId),
        )

        assertCardError(CardErrorCode.DUPLICATE_CARD) {
            CardDeck.ofInstances(instances, listOf(def))
        }
    }

    @Test
    fun `explicit instances require a known definition`() {
        val def = definition("a")
        val instance = CardInstance(CardInstanceId(1L), CardDefinitionId("missing"))

        assertCardError(CardErrorCode.DEFINITION_NOT_FOUND) {
            CardDeck.ofInstances(listOf(instance), listOf(def))
        }
    }

    @Test
    fun `owner is applied to generated instances`() {
        val deck = CardDeck.of(
            definitions = listOf(definition("a"), definition("b")),
            owner = "alice",
        )
        assertTrue(deck.instances.all { it.owner == "alice" })
        assertEquals(CardInstanceId(2L), deck.instanceOf(CardInstanceId(2L)).instanceId)
        assertEquals("b", deck.definitionOf(CardInstanceId(2L)).name)
    }

    @Test
    fun `definition and instance lookup reject unknown ids`() {
        val deck = CardDeck.of(listOf(definition("a")))
        assertCardError(CardErrorCode.CARD_NOT_FOUND) {
            deck.instanceOf(CardInstanceId(99L))
        }
        assertCardError(CardErrorCode.CARD_NOT_FOUND) {
            deck.definitionOf(CardInstanceId(99L))
        }
    }
}
