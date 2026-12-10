package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Событие завершения торговой операции.
 *
 * Публикуется MarketSlices после успешной buy/sell.
 * Используется для:
 * - ReputationEngine (witness factionOpinions[player] += 1)
 * - ActivityEngine (TRADE condition)
 * - Debug/logging
 *
 * TradeEvent — устаревшее название, используется TradeCompletedEvent.
 */
data class TradeCompletedEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("playerId") val playerId: String,
    @JsonProperty("marketFaction") val marketFaction: String?,
    @JsonProperty("systemId") val systemId: String,
    @JsonProperty("type") val type: String,  // "buy" или "sell"
    @JsonProperty("templateId") val templateId: String,
    @JsonProperty("qty") val qty: Int,
) : GameEvent
