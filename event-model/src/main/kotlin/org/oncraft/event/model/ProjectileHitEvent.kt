package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class ProjectileHitEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("shooterId") val shooterId: String,
    @JsonProperty("targetId") val targetId: String,
    @JsonProperty("damage") val damage: Int,
    @JsonProperty("shieldAbsorbed") val shieldAbsorbed: Int,
    @JsonProperty("hullDamage") val hullDamage: Int,
    @JsonProperty("systemId") val systemId: String = "",
) : GameEvent
