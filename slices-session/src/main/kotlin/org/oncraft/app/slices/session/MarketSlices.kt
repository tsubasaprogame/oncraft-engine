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

typealias MarketStockSnapshot = Map<String, Map<String, Int>>

/**
 * Serializes all market transactions against PlayerState.
 *
 * Every successful buy or sell performs exactly one playerEngine.restore
 * with the state returned by MarketEngine, so credits and goods land in a
 * single atomic snapshot. No split restore (TD-22: two restores open a
 * loss window).
 *
 * Market snapshots are replaced atomically with successful trades and stock
 * restoration; dynamic pricing (F3) can extend the same caller contract.
 *
 * TD-80/3e-3: публикует TradeCompletedEvent после успешной сделки.
 * Используется ReputationEngine для witness factionOpinions.
 */
class MarketSlices(
    markets: Map<String, Market>,
    private val engine: MarketEngine,
    private val playerEngine: PlayerEngine,
    private val eventBus: org.oncraft.event.model.EventBus? = null,
    private val systemIdResolver: () -> String? = { null }
) {
    init {
        markets.forEach { (facilityId, market) ->
            val templateIds = mutableSetOf<String>()
            market.tabs.flatMap { it.offers }.forEach { offer ->
                require(templateIds.add(offer.templateId)) {
                    "Duplicate market templateId '${offer.templateId}' in facility '$facilityId'"
                }
            }
        }
    }

    private val mutex = Mutex()
    private val bootstrapMarkets: Map<String, Market> = markets.toMap()

    @Volatile
    private var markets: Map<String, Market> = bootstrapMarkets

    /** Market authored for facilityId, or null. */
    suspend fun market(facilityId: String): Market? = mutex.withLock {
        markets[facilityId]
    }

    /**
     * Non-suspending read for the NPC hangar economy.
     *
     * Returns the current snapshot (player trades mutate the same map), so
     * NPCs see up-to-date prices/stock. NPC purchases do not mutate stock
     * yet; player trades must still go through [buy]/[sell] under the mutex.
     */
    fun marketSnapshot(facilityId: String): Market? = markets[facilityId]

    fun stockSnapshot(): MarketStockSnapshot {
        val snapshot = markets
        return snapshot.toSortedMap().mapNotNull { (facilityId, market) ->
            val stocks = market.tabs.flatMap { it.offers }
                .filter { it.stock != null }
                .sortedBy { it.templateId }
                .associate { it.templateId to it.stock!! }
            if (stocks.isEmpty()) null else facilityId to stocks
        }.toMap()
    }

    suspend fun restoreStock(snapshot: MarketStockSnapshot) = mutex.withLock {
        snapshot.forEach { (facilityId, stocks) ->
            stocks.forEach { (templateId, stock) ->
                require(stock >= 0) { "Negative market stock: $facilityId/$templateId=$stock" }
            }
        }
        markets = bootstrapMarkets.mapValues { (facilityId, market) ->
            val saved = snapshot[facilityId].orEmpty()
            market.copy(
                tabs = market.tabs.map { tab ->
                    tab.copy(
                        offers = tab.offers.map { offer ->
                            if (offer.stock == null) offer
                            else offer.copy(stock = saved[offer.templateId] ?: offer.stock)
                        },
                    )
                },
            )
        }
    }

    /**
     * Buy qty of template templateId at facilityId.
     * On Success the PlayerState has already been restored.
     * Публикует TradeCompletedEvent.
     */
    suspend fun buy(facilityId: String, templateId: String, qty: Int, tick: Long = 0L): BuyResult =
        mutex.withLock {
            val market = markets[facilityId] ?: return@withLock BuyResult.NotFound
            val state  = readPlayerState()      ?: return@withLock BuyResult.NotFound
            // TD-22 Ф3a: тир корабля игрока — гейт на minTier.
            val result = engine.buy(state, market, templateId, qty, playerTier(state))
            if (result is BuyResult.Success) {
                val updated = markets.withStockDelta(facilityId, templateId, -qty)
                playerEngine.restore(result.newState, tick)
                markets = updated
                publishTradeEvent(result, market, "buy", tick)
            }
            result
        }

    /**
     * Sell qty of instance instanceId at facilityId.
     * On Success the PlayerState has already been restored.
     * Публикует TradeCompletedEvent.
     */
    suspend fun sell(facilityId: String, instanceId: String, qty: Int, tick: Long = 0L): SellResult =
        mutex.withLock {
            val market = markets[facilityId] ?: return@withLock SellResult.NotFound
            val state  = readPlayerState()      ?: return@withLock SellResult.NotFound
            val result = engine.sell(state, market, instanceId, qty, playerTier(state))
            if (result is SellResult.Success) {
                val updated = markets.withStockDelta(facilityId, result.templateId, result.qty)
                playerEngine.restore(result.newState, tick)
                markets = updated
                publishTradeEvent(result, market, "sell", tick)
            }
            result
        }

    private fun Map<String, Market>.withStockDelta(
        facilityId: String,
        templateId: String,
        delta: Int,
    ): Map<String, Market> {
        val market = getValue(facilityId)
        val updated = market.copy(
            tabs = market.tabs.map { tab ->
                tab.copy(
                    offers = tab.offers.map { offer ->
                        if (offer.templateId != templateId || offer.stock == null) offer
                        else offer.copy(stock = Math.addExact(offer.stock!!, delta))
                    },
                )
            },
        )
        return this + (facilityId to updated)
    }

    /**
     * Опубликовать TradeCompletedEvent после успешной сделки.
     * Используется ReputationEngine для witness factionOpinions.
     */
    private fun publishTradeEvent(
        result: BuyResult.Success,
        market: Market,
        type: String,
        tick: Long
    ) {
        val systemId = systemIdResolver() ?: return
        val marketFaction = market.factionId

        eventBus?.publish(
            TradeCompletedEvent(
                eventId = EventFactory.nextId(),
                timestampMs = EventFactory.at(tick),
                playerId = playerEngine.playerId,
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
        type: String,
        tick: Long
    ) {
        val systemId = systemIdResolver() ?: return
        val marketFaction = market.factionId

        eventBus?.publish(
            TradeCompletedEvent(
                eventId = EventFactory.nextId(),
                timestampMs = EventFactory.at(tick),
                playerId = playerEngine.playerId,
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

    /**
     * TD-22 Ф3a: тир корабля игрока (`mk1`/`mk2`/`mk3`).
     *
     * Берётся из `hullId` активного корабля — по решению 2026-10-21 корпус
     * и есть уровень корабля. `null`, если корабля или корпуса нет — тогда
     * доступны только товары без `minTier`.
     */
    private fun playerTier(state: PlayerState.Active): String? {
        val hullId = state.activeShip?.hullId ?: return null
        return TIER_PATTERN.find(hullId)?.groupValues?.get(1)
    }

    private companion object {
        /** `hull_mk2` / `hull_courier_mk1` → `mk2` / `mk1`. */
        val TIER_PATTERN = Regex("(mk\\d)")
    }
}
