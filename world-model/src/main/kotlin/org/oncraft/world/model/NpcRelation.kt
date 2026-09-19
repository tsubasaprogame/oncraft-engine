package org.oncraft.world.model

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Личное отношение одного NPC к одному игроку.
 * Дополняет faction reputation. См. 3.17 AI_CONTEXT.
 *
 * reputation — -100..+100.
 * notes — короткие факты для LLM («убил брата», «помог в бою»).
 */
data class NpcRelation(
    @JsonProperty("playerId") val playerId: String,
    @JsonProperty("reputation") val reputation: Int = 0,
    @JsonProperty("lastInteractionTick") val lastInteractionTick: Long? = null,
    @JsonProperty("notes") val notes: List<String> = emptyList()
) {
    init {
        require(playerId.isNotBlank()) { "playerId must not be blank" }
        require(reputation in -100..100) { "reputation must be in [-100, 100], got $reputation" }
    }

    fun adjusted(delta: Int): NpcRelation =
        copy(reputation = (reputation + delta).coerceIn(-100, 100))

    fun withInteraction(tick: Long): NpcRelation =
        copy(lastInteractionTick = tick)

    fun withNote(note: String): NpcRelation =
        copy(notes = notes + note)
}
