package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * reason: KILLED, ESCAPED, LEFT_SYSTEM, UNKNOWN.
 */
data class NpcDespawnedEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("npcId") val npcId: String,
    @JsonProperty("systemId") val systemId: String,
    @JsonProperty("reason") val reason: String,
) : GameEvent
