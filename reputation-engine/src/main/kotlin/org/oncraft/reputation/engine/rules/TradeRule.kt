package org.oncraft.reputation.engine.rules

import org.oncraft.event.model.GameEvent
import org.oncraft.event.model.TradeEvent
import org.oncraft.reputation.model.ReputationContext
import org.oncraft.reputation.model.ReputationDelta
import org.oncraft.reputation.model.ReputationRule

/** Rewards a completed player trade with the target faction. */
class TradeRule : ReputationRule {
    override val id = "player_trade_faction"

    override fun appliesTo(event: GameEvent): Boolean = event is TradeEvent

    override fun computeDelta(event: GameEvent, context: ReputationContext): ReputationDelta {
        val trade = event as TradeEvent
        return if (trade.actorId == context.playerId && trade.targetId.isNotBlank() && trade.value > 0) {
            ReputationDelta(mapOf(trade.targetId to 1), id)
        } else {
            ReputationDelta.EMPTY
        }
    }
}
