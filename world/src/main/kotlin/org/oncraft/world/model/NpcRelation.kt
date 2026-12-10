package org.oncraft.world.model

import com.fasterxml.jackson.annotation.JsonAlias
import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Направленное личное отношение NPC к стабильному субъекту.
 *
 * Ключ [PersistentInstance.relations] и [targetId] — stable actor ID: playerId
 * для игрока или PersistentInstance.instanceId для NPC. Старые save с playerId
 * принимаются через JsonAlias.
 */
data class NpcRelation(
    @JsonProperty("targetId") @JsonAlias("playerId") val targetId: String,
    @JsonProperty("reputation") val reputation: Int = 0,
    @JsonProperty("lastInteractionTick") val lastInteractionTick: Long? = null,
    @JsonProperty("notes") val notes: List<String> = emptyList()
) {
    init {
        require(targetId.isNotBlank()) { "targetId must not be blank" }
        require(reputation in -100..100) { "reputation must be in [-100, 100], got $reputation" }
    }

    fun adjusted(delta: Int): NpcRelation =
        copy(reputation = (reputation + delta).coerceIn(-100, 100))

    fun withInteraction(tick: Long): NpcRelation =
        copy(lastInteractionTick = tick)

    fun withNote(note: String): NpcRelation =
        copy(notes = notes + note)
}
