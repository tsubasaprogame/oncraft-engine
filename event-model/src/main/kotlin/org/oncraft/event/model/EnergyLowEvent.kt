package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class EnergyLowEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("shipId") val shipId: String,
    @JsonProperty("energy") val energy: Int,
    @JsonProperty("maxEnergy") val maxEnergy: Int,
) : GameEvent
