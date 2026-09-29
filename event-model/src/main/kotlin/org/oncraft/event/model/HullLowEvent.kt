package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class HullLowEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("shipId") val shipId: String,
    @JsonProperty("hullHp") val hullHp: Int,
    @JsonProperty("maxHullHp") val maxHullHp: Int,
) : GameEvent
