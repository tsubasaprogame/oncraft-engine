package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-21.6: Activity завершена, но ждёт сдачи у выдающего.
 */
data class ActivityReadyToTurnInEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("playerId") val playerId: String,
    @JsonProperty("activityId") val activityId: String,
    @JsonProperty("giverId") val giverId: String? = null,
) : GameEvent
