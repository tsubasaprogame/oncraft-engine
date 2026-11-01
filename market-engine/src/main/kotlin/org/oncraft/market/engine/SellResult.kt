package org.oncraft.market.engine

import org.oncraft.player.model.PlayerState

sealed interface SellResult {
    data class Success(
        val newState: PlayerState.Active,
        val totalPrice: Long,
        val templateId: String,
        val qty: Int
    ) : SellResult
    data object NotFound : SellResult
    data object NotEnoughItems : SellResult
    data object InvalidQty : SellResult

    /** TD-22 Ф3a: тир корабля ниже требуемого для этого товара. */
    data object Locked : SellResult
}