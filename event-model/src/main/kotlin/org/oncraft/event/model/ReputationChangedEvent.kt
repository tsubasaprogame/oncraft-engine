package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class ReputationChangedEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("playerId") val playerId: String,
    @JsonProperty("factionId") val factionId: String,
    @JsonProperty("oldValue") val oldValue: Int,
    @JsonProperty("newValue") val newValue: Int,
    @JsonProperty("delta") val delta: Int
) : GameEvent
