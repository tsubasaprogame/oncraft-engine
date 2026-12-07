package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class LocationEnteredEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("questId") val questId: String,
    @JsonProperty("locationId") val locationId: String,
    @JsonProperty("locationTitle") val locationTitle: String
) : GameEvent
