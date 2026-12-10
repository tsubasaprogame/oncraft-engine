package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class FacilityEnteredEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("planetId") val planetId: String,
    @JsonProperty("facilityId") val facilityId: String,
    @JsonProperty("facilityType") val facilityType: String
) : GameEvent
