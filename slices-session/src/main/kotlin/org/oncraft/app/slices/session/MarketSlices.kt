package org.oncraft.app.slices.session

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.oncraft.core.errors.Result
import org.oncraft.event.model.EventFactory
import org.oncraft.event.model.TradeCompletedEvent
import org.oncraft.market.engine.BuyResult
import org.oncraft.market.engine.MarketEngine
import org.oncraft.market.engine.SellResult
import org.oncraft.market.model.Market
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState

/**
 * Serializes all market transactions against PlayerState.
 *
 * Every successful buy or sell performs exactly one playerEngine.restore
 * with the state returned by MarketEngine, so credits and goods land in a
 * single atomic snapshot. No split restore (TD-22: two restores open a
 * loss window).
 *
 * Markets are static after bootstrap in TD-22 F2.4. Dynamic pricing (F3)
 * can extend this class; the caller contract stays the same.
 *
 * TD-80/3e-3: публикует TradeCompletedEvent после успешной сделки.
 * Используется ReputationEngine для witness factionOpinions.
 */
class MarketSlices(
    private val markets: Map<String, Market>,
    private val engine: MarketEngine,
    private val playerEngine: PlayerEngine,
    private val eventBus: org.oncraft.event.model.EventBus? = null,
    private val systemIdResolver: () -> String? = { null }
) {
    private val mutex = Mutex()

    /** Market authored for facilityId, or null. */
    suspend fun market(facilityId: String): Market? = mutex.withLock {
        markets[facilityId]
    }

    /**
     * Buy qty of template templateId at facilityId.
     * On Success the PlayerState has already been restored.
     * Публикует TradeCompletedEvent.
     */
    suspend fun buy(facilityId: String, templateId: String, qty: Int): BuyResult =
        mutex.withLock {
            val market = markets[facilityId] ?: return@withLock BuyResult.NotFound
            val state  = readPlayerState()      ?: return@withLock BuyResult.NotFound
            val result = engine.buy(state, market, templateId, qty)
            if (result is BuyResult.Success) {
                playerEngine.restore(result.newState)
                publishTradeEvent(result, market, "buy")
            }
            result
        }

    /**
     * Sell qty of instance instanceId at facilityId.
     * On Success the PlayerState has already been restored.
     * Публикует TradeCompletedEvent.
     */
    suspend fun sell(facilityId: String, instanceId: String, qty: Int): SellResult =
        mutex.withLock {
            val market = markets[facilityId] ?: return@withLock SellResult.NotFound
            val state  = readPlayerState()      ?: return@withLock SellResult.NotFound
            val result = engine.sell(state, market, instanceId, qty)
            if (result is SellResult.Success) {
                playerEngine.restore(result.newState)
                publishTradeEvent(result, market, "sell")
            }
            result
        }

    /**
     * Опубликовать TradeCompletedEvent после успешной сделки.
     * Используется ReputationEngine для witness factionOpinions.
     */
    private fun publishTradeEvent(
        result: BuyResult.Success,
        market: Market,
        type: String
    ) {
        val systemId = systemIdResolver() ?: return
        val marketFaction = market.factionId

        eventBus?.publish(
            TradeCompletedEvent(
                eventId = EventFactory.nextId(),
                timestampMs = EventFactory.now(),
                playerId = "local_player",
                marketFaction = marketFaction,
                systemId = systemId,
                type = type,
                templateId = result.templateId,
                qty = result.qty
            )
        )
    }

    private fun publishTradeEvent(
        result: SellResult.Success,
        market: Market,
        type: String
    ) {
        val systemId = systemIdResolver() ?: return
        val marketFaction = market.factionId

        eventBus?.publish(
            TradeCompletedEvent(
                eventId = EventFactory.nextId(),
                timestampMs = EventFactory.now(),
                playerId = "local_player",
                marketFaction = marketFaction,
                systemId = systemId,
                type = type,
                templateId = result.templateId,
                qty = result.qty
            )
        )
    }

    private suspend fun readPlayerState(): PlayerState.Active? {
        val current = playerEngine.current()
        return (current as? Result.Success)?.value as? PlayerState.Active
    }
}
