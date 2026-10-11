package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

enum class TradeReason {
    BUY,
    SELL,
}

data class TradeEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("actorId") val actorId: String,
    @JsonProperty("targetId") val targetId: String,
    @JsonProperty("value") val value: Long,
    @JsonProperty("reason") val reason: TradeReason,
) : GameEvent
