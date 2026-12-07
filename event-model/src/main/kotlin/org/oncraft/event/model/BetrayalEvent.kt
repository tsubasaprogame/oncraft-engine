package org.oncraft.event.model

import com.fasterxml.jackson.annotation.JsonCreator
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Событие предательства: NPC той же фракции атакует другого NPC этой фракции.
 *
 * Публикуется ReputationEngineAdapter при same-faction WeaponFiredEvent.
 * Используется ReputationEngine для witness factionOpinions.
 *
 * MVP trigger: WeaponFiredEvent с attacker.faction == target.faction.
 */
data class BetrayalEvent @JsonCreator constructor(
    @JsonProperty("eventId") override val eventId: String,
    @JsonProperty("timestampMs") override val timestampMs: Long,
    @JsonProperty("attackerId") val attackerId: String,
    @JsonProperty("victimId") val victimId: String,
    @JsonProperty("faction") val faction: String,
    @JsonProperty("systemId") val systemId: String,
) : GameEvent
