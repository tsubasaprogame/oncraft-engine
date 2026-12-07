package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class FuelLowEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("shipId") val shipId: String,
    @JsonProperty("fuel") val fuel: Double,
    @JsonProperty("maxFuel") val maxFuel: Double,
) : GameEvent
