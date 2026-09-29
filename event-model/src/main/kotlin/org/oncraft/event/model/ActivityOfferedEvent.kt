package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-21: Activity предложена игроку (в диалоге, на станции, etc).
 */
data class ActivityOfferedEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("playerId") val playerId: String,
    @JsonProperty("activityId") val activityId: String,
    @JsonProperty("source") val source: String,
    @JsonProperty("sourceId") val sourceId: String? = null,
) : GameEvent
