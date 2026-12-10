package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

data class CombatStartedEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("playerId") val playerId: String,
    @JsonProperty("enemyId") val enemyId: String,
    @JsonProperty("enemyFaction") val enemyFaction: String?,
    @JsonProperty("systemId") val systemId: String,
) : GameEvent
