package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class ActivityCompletedEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("playerId") val playerId: String,
    @JsonProperty("activityId") val activityId: String,
    @JsonProperty("creditsReward") val creditsReward: Long = 0,
) : GameEvent
