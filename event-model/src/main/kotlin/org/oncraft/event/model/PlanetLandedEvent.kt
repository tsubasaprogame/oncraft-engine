package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class PlanetLandedEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("systemId") val systemId: String,
    @JsonProperty("planetId") val planetId: String,
    @JsonProperty("planetName") val planetName: String
) : GameEvent
