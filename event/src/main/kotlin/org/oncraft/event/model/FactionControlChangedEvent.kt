package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-21 / TD-20.7: faction established control over system.
 * Needed for living world (aggregate tick).
 */
data class FactionControlChangedEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("systemId") val systemId: String,
    @JsonProperty("factionId") val factionId: String,
    @JsonProperty("oldInfluence") val oldInfluence: Double,
    @JsonProperty("newInfluence") val newInfluence: Double,
) : GameEvent
