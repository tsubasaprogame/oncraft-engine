package org.oncraft.market.engine

import org.oncraft.market.model.Market
import org.oncraft.market.model.MarketKind
import org.oncraft.market.model.MarketOffer
import org.oncraft.market.model.MarketTab
import org.oncraft.player.model.PlayerState
import org.oncraft.ship.model.ShipInstance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class MarketStockTest {
    private val player = PlayerState.Active(
        playerId = "p",
        credits = 1_000,
        ships = listOf(ShipInstance(id = "s", templateId = "scout", name = "S", hullId = "hull_mk1")),
        activeShipId = "s",
    )

    private fun market(stock: Int?) = Market(
        facilityId = "market",
        tabs = listOf(
            MarketTab(
                id = "modules",
                labelKey = "modules",
                offers = listOf(MarketOffer(MarketKind.MODULE, "laser_mk1", 100, stock = stock)),
            ),
        ),
    )

    @Test
    fun `finite stock permits exact remaining quantity`() {
        val result = MarketEngine.buy(player, market(stock = 2), "laser_mk1", 2, "mk1")

        assertIs<BuyResult.Success>(result)
        assertEquals(800, result.newState.credits)
        assertEquals(2, result.newState.inventory.totalCount("laser_mk1"))
    }

    @Test
    fun `quantity above finite stock is rejected without player mutation`() {
        val result = MarketEngine.buy(player, market(stock = 1), "laser_mk1", 2, "mk1")

        assertEquals(BuyResult.NotEnoughStock, result)
        assertEquals(1_000, player.credits)
        assertEquals(0, player.inventory.totalCount("laser_mk1"))
    }

    @Test
    fun `zero finite stock rejects purchase`() {
        assertEquals(
            BuyResult.NotEnoughStock,
            MarketEngine.buy(player, market(stock = 0), "laser_mk1", 1, "mk1"),
        )
    }

    @Test
    fun `null stock remains unlimited`() {
        assertIs<BuyResult.Success>(
            MarketEngine.buy(player.copy(credits = 2_000), market(stock = null), "laser_mk1", 20, "mk1"),
        )
    }
}
