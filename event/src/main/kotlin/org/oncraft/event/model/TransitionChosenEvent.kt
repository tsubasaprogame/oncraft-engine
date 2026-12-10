package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class TransitionChosenEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("questId") val questId: String,
    @JsonProperty("transitionId") val transitionId: String,
    @JsonProperty("fromLocationId") val fromLocationId: String,
    @JsonProperty("toLocationId") val toLocationId: String
) : GameEvent
