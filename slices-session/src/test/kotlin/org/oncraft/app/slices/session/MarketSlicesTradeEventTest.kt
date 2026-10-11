package org.oncraft.app.slices.session

import kotlinx.coroutines.runBlocking
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.event.model.EventListener
import org.oncraft.event.model.TradeEvent
import org.oncraft.event.model.TradeReason
import org.oncraft.market.engine.BuyResult
import org.oncraft.market.engine.MarketEngine
import org.oncraft.market.engine.SellResult
import org.oncraft.market.model.Market
import org.oncraft.market.model.MarketKind
import org.oncraft.market.model.MarketOffer
import org.oncraft.market.model.MarketTab
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class MarketSlicesTradeEventTest {
    @Test
    fun `successful buy and sell publish faction trade events`() = runBlocking {
        val bus = InMemoryEventBus()
        val player = PlayerEngine("player-1", PlayerState.Active("player-1", credits = 100), bus)
        val events = mutableListOf<TradeEvent>()
        bus.subscribe(EventListener { if (it is TradeEvent) events += it })
        val market = Market(
            facilityId = "market-1",
            factionId = "traders",
            tabs = listOf(MarketTab("items", "items", offers = listOf(
                MarketOffer(MarketKind.ITEM, "ore", 10),
            ))),
        )
        val slices = MarketSlices(mapOf(market.facilityId to market), MarketEngine, player, bus)

        assertIs<BuyResult.Success>(slices.buy("market-1", "ore", 1))
        val itemId = (player.current() as org.oncraft.core.errors.Result.Success).value.inventory.all().single().id
        assertIs<SellResult.Success>(slices.sell("market-1", itemId, 1))

        assertEquals(listOf(TradeReason.BUY, TradeReason.SELL), events.map { it.reason })
        assertEquals(listOf("player-1", "player-1"), events.map { it.actorId })
        assertEquals(listOf("traders", "traders"), events.map { it.targetId })
        assertEquals(listOf(10L, 5L), events.map { it.value })
    }
}
