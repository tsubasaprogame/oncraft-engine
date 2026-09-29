package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-21: игрок подлетел к планете в зону посадки.
 * Отдельно от ShipApproached — планеты особенные.
 */
data class PlanetApproachedEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("playerId") val playerId: String,
    @JsonProperty("planetId") val planetId: String,
    @JsonProperty("systemId") val systemId: String,
) : GameEvent
