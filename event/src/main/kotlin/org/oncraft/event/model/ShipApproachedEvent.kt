package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-21: игрок приблизился к объекту на определённое расстояние.
 */
data class ShipApproachedEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("playerId") val playerId: String,
    @JsonProperty("targetId") val targetId: String,
    @JsonProperty("targetType") val targetType: String,
    @JsonProperty("distance") val distance: Double,
) : GameEvent
