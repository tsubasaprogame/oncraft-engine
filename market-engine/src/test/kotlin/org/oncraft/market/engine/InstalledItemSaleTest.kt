package org.oncraft.market.engine

import org.oncraft.inventory.model.Inventory
import org.oncraft.item.model.ItemInstance
import org.oncraft.market.model.Market
import org.oncraft.market.model.MarketKind
import org.oncraft.market.model.MarketOffer
import org.oncraft.market.model.MarketTab
import org.oncraft.player.model.PlayerState
import org.oncraft.ship.model.ShipInstance
import kotlin.test.Test
import kotlin.test.assertEquals

class InstalledItemSaleTest {
    @Test
    fun `installed item cannot be sold for credits`() {
        val item = ItemInstance.single("installed", "laser_mk1")
        val state = PlayerState.Active(
            playerId = "p",
            credits = 100,
            inventory = Inventory.EMPTY.putInstalled(item),
            ships = listOf(ShipInstance(id = "s", templateId = "t", name = "S", hullId = "hull_mk1")),
            activeShipId = "s",
        )
        val market = Market(
            facilityId = "market",
            tabs = listOf(
                MarketTab(
                    id = "modules",
                    labelKey = "modules",
                    offers = listOf(MarketOffer(MarketKind.MODULE, "laser_mk1", 50)),
                ),
            ),
        )

        assertEquals(SellResult.NotEnoughItems, MarketEngine.sell(state, market, item.id, 1))
        assertEquals(100, state.credits)
        assertEquals(item, state.inventory.find(item.id))
    }
}
