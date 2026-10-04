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
        qty: Int
    ): BuyResult {
        if (qty <= 0) return BuyResult.InvalidQty

        val offer = market.tabs
            .flatMap { it.offers }
            .firstOrNull { it.templateId == templateId }
            ?: return BuyResult.NotFound

        val total = offer.price * qty
        if (state.credits < total) return BuyResult.NotEnoughCredits

        // TODO TD-23: stock check (shared at host)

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
        qty: Int
    ): SellResult {
        if (qty <= 0) return SellResult.InvalidQty

        val item = state.inventory.find(instanceId) ?: return SellResult.NotFound
        val templateId = item.templateId

        val offer = market.tabs
            .flatMap { it.offers }
            .firstOrNull { it.templateId == templateId }
            ?: return SellResult.NotFound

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