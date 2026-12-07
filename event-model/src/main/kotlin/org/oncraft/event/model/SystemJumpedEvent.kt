package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class SystemJumpedEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("fromSystemId") val fromSystemId: String,
    @JsonProperty("toSystemId") val toSystemId: String,
    @JsonProperty("fuelCost") val fuelCost: Int,
    @JsonProperty("fuelLeft") val fuelLeft: Int
) : GameEvent
