package org.oncraft.market.engine

import org.oncraft.item.model.ItemFactory
import org.oncraft.market.model.Market
import org.oncraft.market.model.MarketKind
import org.oncraft.player.model.PlayerState
import kotlin.math.roundToLong

/**
 * TD-22 F2: stateless market engine.
 *
 * Does NOT touch PlayerEngine, does NOT publish events -
 * MarketSlices handles that.
 *
 * Returns a new state (atomic copy) - Slices performs ONE restore.
 *
 * Coop: stock/prices are shared at host; credits/inventory are per-player.
 * Currently stock=null (infinite); shared mechanics arrive in TD-23.
 */
object MarketEngine {

    fun buy(
        state: PlayerState.Active,
        market: Market,
        templateId: String,
        qty: Int,
        /**
         * TD-22 Ф3a: тир корабля игрока для проверки доступа.
         *
         * Необязателен, чтобы не ломать существующие вызовы и тесты:
         * без него `minTier` не ограничивает.
         */
        playerTier: String? = null,
    ): BuyResult {
        if (qty <= 0) return BuyResult.InvalidQty

        val located = MarketAccess.findOffer(market, templateId)
            ?: return BuyResult.NotFound
        val (tab, offer) = located

        // TD-22 Ф3a: minTier проверялся только на бумаге — теперь в одном месте.
        when (val block = MarketAccess.blockReason(state, tab, offer, playerTier)) {
            null -> Unit
            is MarketAccessBlock.TierTooLow -> return BuyResult.Locked
            MarketAccessBlock.OfferMissing -> return BuyResult.NotFound
        }

        val total = offer.price * qty
        if (state.credits < total) return BuyResult.NotEnoughCredits

        // TD-23: stock проверяется на хосте (общий склад в кооп).
        // Сейчас stock = null = бесконечно, поле сохранено для будущего.

        return when (offer.kind) {
            MarketKind.MODULE, MarketKind.ITEM -> {
                val newItem = ItemFactory.create(templateId, count = qty)
                val newState = state.copy(
                    credits = state.credits - total,
                    inventory = state.inventory.add(newItem),
                    version = state.version + 1
                )
                BuyResult.Success(newState, total, templateId, qty)
            }
        }
    }

    fun sell(
        state: PlayerState.Active,
        market: Market,
        instanceId: String,
        qty: Int,
        playerTier: String? = null,
    ): SellResult {
        if (qty <= 0) return SellResult.InvalidQty

        val item = state.inventory.find(instanceId) ?: return SellResult.NotFound
        val templateId = item.templateId

        val located = MarketAccess.findOffer(market, templateId)
            ?: return SellResult.NotFound
        val (tab, offer) = located

        // TD-22 Ф3a: тот же гейт, что и на покупке — иначе продать топ-модуль
        // низким тиром было бы можно, а купить — нет. Это была бы дыра.
        when (val block = MarketAccess.blockReason(state, tab, offer, playerTier)) {
            null -> Unit
            is MarketAccessBlock.TierTooLow -> return SellResult.Locked
            MarketAccessBlock.OfferMissing -> return SellResult.NotFound
        }

        if (item.count < qty) return SellResult.NotEnoughItems

        val unitPrice = (offer.price * market.sellMultiplier).roundToLong()
        val total = unitPrice * qty

        val newInv = state.inventory.reduceInstance(instanceId, qty)
        val newState = state.copy(
            credits = state.credits + total,
            inventory = newInv,
            version = state.version + 1
        )
        return SellResult.Success(newState, total, templateId, qty)
    }
}