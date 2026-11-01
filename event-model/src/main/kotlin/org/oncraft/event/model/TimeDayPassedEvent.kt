package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class TimeDayPassedEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("currentTick") val currentTick: Long,
    @JsonProperty("totalDaysElapsed") val totalDaysElapsed: Long,
) : GameEvent
