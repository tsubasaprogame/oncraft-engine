package org.oncraft.market.engine

import org.oncraft.player.model.PlayerState

sealed interface BuyResult {
data class Success(
        val newState: PlayerState.Active,
        val totalPrice: Long,
        val templateId: String,
        val qty: Int
    ) : BuyResult
    data object NotFound : BuyResult
    data object NotEnoughCredits : BuyResult
    data object NotEnoughStock : BuyResult
    data object Locked : BuyResult
    data object InvalidQty : BuyResult

    /** TD-22 Ф3a: у игрока нет корабля с корпусом — торговать нечем. */
    data object NoShip : BuyResult

    /** TD-22 Ф3a: репутация у фракции-владельца рынка ниже требуемой. */
    data object ReputationTooLow : BuyResult

    /**
     * Фракция закрыла торговлю: репутация упала до порога
     * [org.oncraft.reputation.model.ReputationThresholds.MARKET_BLOCK] или ниже.
     *
     * Отличие от [ReputationTooLow]: там не хватает допуска к топ-товару,
     * а здесь закрыт весь рынок этой фракции.
     */
    data object MarketClosed : BuyResult
}
