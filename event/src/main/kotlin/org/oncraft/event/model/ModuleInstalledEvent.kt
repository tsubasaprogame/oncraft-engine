package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class ModuleInstalledEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("playerId") val playerId: String,
    @JsonProperty("shipId") val shipId: String,
    @JsonProperty("moduleId") val moduleId: String,
    @JsonProperty("slotIndex") val slotIndex: Int,
) : GameEvent
