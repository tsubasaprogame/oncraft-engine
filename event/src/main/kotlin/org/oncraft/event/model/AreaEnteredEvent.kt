package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-21: корабль вошёл в зону (радиус станции, астероидное поле, etc).
 * areaType: STATION_RADIUS, ASTEROID_FIELD, JUMP_POINT_RADIUS, CUSTOM.
 */
data class AreaEnteredEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("playerId") val playerId: String,
    @JsonProperty("areaId") val areaId: String,
    @JsonProperty("areaType") val areaType: String,
) : GameEvent
