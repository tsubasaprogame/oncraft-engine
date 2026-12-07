package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * outcome: VICTORY, DEFEAT, FLED, ABORTED, DRAW.
 */
data class CombatEndedEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("playerId") val playerId: String,
    @JsonProperty("enemyId") val enemyId: String,
    @JsonProperty("outcome") val outcome: String,
    @JsonProperty("turnsCount") val turnsCount: Int,
) : GameEvent
