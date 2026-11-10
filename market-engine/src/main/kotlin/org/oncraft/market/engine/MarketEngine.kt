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
 * Null stock is infinite; finite stock is validated here and mutated by MarketSlices.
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

        // TD-22 Ф3a: явный отказ вместо молчаливого «нет тира».
        // `tierRank(null) = 0` случайно спасал от эксплойта (снял корпус —
        // купил топ), но это неявная защита: поменяет кто-то ранг null
        // на MAX_VALUE ради другой задачи — и дыра откроется. Проверка явная.
        if (state.activeShip?.hullId == null) return BuyResult.NoShip

        val located = MarketAccess.findOffer(market, templateId)
            ?: return BuyResult.NotFound
        val (tab, offer) = located

        // TD-22 Ф3a: minTier и minReputation проверяются в одном месте.
        when (MarketAccess.blockReason(state, tab, offer, playerTier, market.factionId)) {
            null -> Unit
            is MarketAccessBlock.TierTooLow -> return BuyResult.Locked
            is MarketAccessBlock.ReputationTooLow -> return BuyResult.ReputationTooLow
            is MarketAccessBlock.MarketClosed -> return BuyResult.MarketClosed
            MarketAccessBlock.OfferMissing -> return BuyResult.NotFound
        }

        val stock = offer.stock
        if (stock != null && qty > stock) return BuyResult.NotEnoughStock

        val total = offer.price * qty
        if (state.credits < total) return BuyResult.NotEnoughCredits

        // Finite stock is checked above; MarketSlices applies the successful
        // trade's stock delta together with the player snapshot.

        return when (offer.kind) {
            // TD-22 Ф3a: корпус — обычный предмет в инвентаре. Установка
            // — отдельное действие игрока (`ShipLoadoutService.installHull`),
            // а не эффект покупки.
            MarketKind.MODULE, MarketKind.ITEM, MarketKind.HULL -> {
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
        if (state.inventory.isInstalled(instanceId)) return SellResult.NotEnoughItems
        val templateId = item.templateId

        val located = MarketAccess.findOffer(market, templateId)
            ?: return SellResult.NotFound
        val (tab, offer) = located

        // TD-22 Ф3a: гейт по тиру — только на ПОКУПКУ.
        //
        // Продажа разрешена всегда: сбил пирата, выпал laser_mk3 — игрок
        // должен иметь возможность его сбыть. Блокировать продажу по тиру
        // значит наказывать за успех: добыча лежит мёртвым грузом, пока
        // не накопишь на новый корпус.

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