package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-21: universal world event (pirate raid, solar flare, caravan, etc).
 * For LLM director and aggregate tick.
 */
data class WorldEventOccurredEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("eventKind") val eventKind: String,
    @JsonProperty("systemId") val systemId: String,
    @JsonProperty("details") val details: Map<String, String> = emptyMap(),
) : GameEvent
