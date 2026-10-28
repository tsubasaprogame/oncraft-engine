package org.oncraft.app.slices.session

import kotlinx.coroutines.runBlocking
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.event.model.EventListener
import org.oncraft.event.model.TradeCompletedEvent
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
    fun `successful buy and sell publish trade completed events`() = runBlocking {
        val bus = InMemoryEventBus()
        // TD-22 Ф3a: без корпуса рынок отказывает (BuyResult.NoShip) —
        // игрок всегда в корабле, фикстура отражает это.
        val ship = org.oncraft.ship.model.ShipInstance(
            id = "s1", templateId = "starter_ship", name = "Ship", hullId = "hull_mk1",
        )
        val player = PlayerEngine(
            "player-1",
            PlayerState.Active("player-1", credits = 100, ships = listOf(ship), activeShipId = "s1"),
            bus,
        )
        val events = mutableListOf<TradeCompletedEvent>()
        bus.subscribe(EventListener { if (it is TradeCompletedEvent) events += it })
        val market = Market(
            facilityId = "market-1",
            factionId = "traders",
            tabs = listOf(MarketTab("items", "items", offers = listOf(
                MarketOffer(MarketKind.ITEM, "ore", 10),
            ))),
        )
        val slices = MarketSlices(
            markets = mapOf(market.facilityId to market),
            engine = MarketEngine,
            playerEngine = player,
            eventBus = bus,
            systemIdResolver = { "sol" }
        )

        assertIs<BuyResult.Success>(slices.buy("market-1", "ore", 1))
        val itemId = (player.current() as org.oncraft.core.errors.Result.Success).value.inventory.all().single().id
        assertIs<SellResult.Success>(slices.sell("market-1", itemId, 1))

        assertEquals(listOf("buy", "sell"), events.map { it.type })
        // ACTIVITY Фаза 4b: событие несёт РЕАЛЬНЫЙ id игрока, а не литерал
        // `"local_player"`. Тестовый игрок — `player-1`.
        assertEquals(listOf("player-1", "player-1"), events.map { it.playerId })
        assertEquals(listOf("traders", "traders"), events.map { it.marketFaction })
        assertEquals(listOf("sol", "sol"), events.map { it.systemId })
        assertEquals(listOf("ore", "ore"), events.map { it.templateId })
    }
}
