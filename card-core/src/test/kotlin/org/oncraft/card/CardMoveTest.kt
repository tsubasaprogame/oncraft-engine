package org.oncraft.card

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CardMoveTest {

    @Test
    fun `top bottom and index positions are applied after source removal`() {
        val table = CardTable.create(listOf("p"))
        val ids = table.addNames("p", listOf("a", "b", "c", "d"))

        table.moveCard(ids[0], ZoneId.PLAY)
        table.moveCard(ids[1], ZoneId.PLAY)
        table.moveCard(ids[2], ZoneId.PLAY, CardPosition.At(0))
        assertEquals(
            listOf(ids[2], ids[0], ids[1]),
            table.cardsIn("p", ZoneId.PLAY).map { it.instanceId },
        )

        table.moveCard(ids[0], ZoneId.PLAY, CardPosition.At(2))
        assertEquals(
            listOf(ids[2], ids[1], ids[0]),
            table.cardsIn("p", ZoneId.PLAY).map { it.instanceId },
        )

        table.moveCard(ids[1], ZoneId.PLAY, CardPosition.Top)
        assertEquals(
            listOf(ids[1], ids[2], ids[0]),
            table.cardsIn("p", ZoneId.PLAY).map { it.instanceId },
        )
        table.checkInvariants()
    }

    @Test
    fun `position bounds have stable errors and do not mutate`() {
        val table = CardTable.create(listOf("p"))
        val ids = table.addNames("p", listOf("a", "b"))
        table.moveCard(ids[0], ZoneId.PLAY)

        assertCardError(CardErrorCode.POSITION_OUT_OF_BOUNDS) {
            table.moveCard(ids[1], ZoneId.PLAY, CardPosition.At(5))
        }
        assertCardError(CardErrorCode.INVALID_POSITION) {
            table.moveCard(ids[1], ZoneId.PLAY, CardPosition.At(-1))
        }

        assertEquals(listOf(ids[0]), table.cardsIn("p", ZoneId.PLAY).map { it.instanceId })
        assertEquals(listOf(ids[1]), table.cardsIn("p", ZoneId.LIBRARY).map { it.instanceId })
        table.checkInvariants()
    }

    @Test
    fun `moving into a full zone fails without mutation`() {
        val config = CardTableConfig(
            zones = defaultZoneConfigs().map {
                if (it.zone == ZoneId.PLAY) it.copy(maxSize = 1) else it
            },
        )
        val table = CardTable.create(listOf("p"), config)
        val ids = table.addNames("p", listOf("a", "b"))

        table.moveCard(ids[0], ZoneId.PLAY)
        assertCardError(CardErrorCode.ZONE_FULL) {
            table.moveCard(ids[1], ZoneId.PLAY)
        }

        assertEquals(listOf(ids[0]), table.cardsIn("p", ZoneId.PLAY).map { it.instanceId })
        assertEquals(listOf(ids[1]), table.cardsIn("p", ZoneId.LIBRARY).map { it.instanceId })
        table.checkInvariants()
    }

    @Test
    fun `same-zone move reorders without changing ownership`() {
        val table = CardTable.create(listOf("p"))
        val ids = table.addNames("p", listOf("a", "b", "c"))

        table.moveCard(ids[2], ZoneId.LIBRARY, CardPosition.Top)
        table.moveCard(ids[2], ZoneId.LIBRARY, CardPosition.Bottom)

        assertEquals(
            listOf(ids[0], ids[1], ids[2]),
            table.cardsIn("p", ZoneId.LIBRARY).map { it.instanceId },
        )
        assertTrue(table.cardsIn("p", ZoneId.LIBRARY).all { it.owner == "p" })
        table.checkInvariants()
    }

    @Test
    fun `unknown card and unknown destination zone are rejected`() {
        val table = CardTable.create(listOf("p"))
        table.addNames("p", listOf("a"))

        assertCardError(CardErrorCode.CARD_NOT_FOUND) {
            table.moveCard(CardInstanceId(999L), ZoneId.HAND)
        }
        assertCardError(CardErrorCode.INVALID_ZONE) {
            table.moveCard(CardInstanceId(1L), ZoneId("NOPE"))
        }
    }
}
