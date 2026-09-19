package org.oncraft.reputation.model

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Расширенная модель отношения игрока к фракции.
 * Дополняет PlayerState.reputation простой Map<String, Int>.
 *
 * reputation: -100..+100 (те же границы, что у NpcRelation).
 * lastChangeTick: когда последний раз менялась.
 * history: последние N изменений (для LLM и UI).
 */
data class FactionStanding(
    @JsonProperty("factionId") val factionId: String,
    @JsonProperty("reputation") val reputation: Int = 0,
    @JsonProperty("lastChangeTick") val lastChangeTick: Long? = null,
    @JsonProperty("history") val history: List<ReputationDelta> = emptyList()
) {
    init {
        require(factionId.isNotBlank()) { "factionId must not be blank" }
        require(reputation in -100..100) { "reputation must be in [-100, 100], got $reputation" }
    }

    fun adjusted(delta: Int, tick: Long, reason: String): FactionStanding {
        val newRep = (reputation + delta).coerceIn(-100, 100)
        val newHistory = (history + ReputationDelta(mapOf(factionId to delta), reason))
            .takeLast(10)
        return copy(
            reputation = newRep,
            lastChangeTick = tick,
            history = newHistory
        )
    }

    /** Уровень отношения для UI/логики. */
    fun tier(): StandingTier = when {
        reputation >= 60 -> StandingTier.ALLIED
        reputation >= 20 -> StandingTier.FRIENDLY
        reputation > -20 -> StandingTier.NEUTRAL
        reputation > -60 -> StandingTier.UNFRIENDLY
        else -> StandingTier.HOSTILE
    }
}

enum class StandingTier {
    ALLIED, FRIENDLY, NEUTRAL, UNFRIENDLY, HOSTILE
}
