package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class WeaponFiredEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("shooterId") val shooterId: String,
    @JsonProperty("weaponId") val weaponId: String,
    @JsonProperty("targetId") val targetId: String,
    @JsonProperty("slotIndex") val slotIndex: Int,
    @JsonProperty("systemId") val systemId: String = "",
) : GameEvent
