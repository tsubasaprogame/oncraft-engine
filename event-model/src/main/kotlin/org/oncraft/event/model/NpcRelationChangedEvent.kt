package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-21: changed NPC attitude toward player.
 * delta: -100..100 (negative = more hostile).
 */
data class NpcRelationChangedEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("playerId") val playerId: String,
    @JsonProperty("npcId") val npcId: String,
    @JsonProperty("oldValue") val oldValue: Int,
    @JsonProperty("newValue") val newValue: Int,
    @JsonProperty("delta") val delta: Int,
) : GameEvent
