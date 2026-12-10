package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class CreditsChangedEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("playerId") val playerId: String,
    @JsonProperty("oldValue") val oldValue: Long,
    @JsonProperty("newValue") val newValue: Long,
    @JsonProperty("delta") val delta: Long
) : GameEvent
