package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * TD-21: корабль уничтожен. Нужен для ActivityEngine (KILL condition)
 * и для LLM-директора.
 */
data class ShipKilledEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("shooterId") val shooterId: String,
    @JsonProperty("targetId") val targetId: String,
    @JsonProperty("targetFaction") val targetFaction: String?,
    @JsonProperty("systemId") val systemId: String,
) : GameEvent
