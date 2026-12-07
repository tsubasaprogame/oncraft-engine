package org.oncraft.reputation.model

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Расширенная модель отношения игрока к фракции.
 * Дополняет PlayerState.reputation простой Map<String, Int>.
 *
 * reputation: -200..+100 — см. [ReputationThresholds] про то, почему нижняя
 * граница глубже обычной сотни.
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
        require(reputation in ReputationThresholds.MIN..ReputationThresholds.MAX) {
            "reputation must be in [${ReputationThresholds.MIN}, ${ReputationThresholds.MAX}], got $reputation"
        }
    }

    fun adjusted(delta: Int, tick: Long, reason: String): FactionStanding {
        val newRep = ReputationThresholds.clamp(reputation + delta)
        val newHistory = (history + ReputationDelta(mapOf(factionId to delta), reason))
            .takeLast(10)
        return copy(
            reputation = newRep,
            lastChangeTick = tick,
            history = newHistory
        )
    }

    /** Уровень отношения для UI/логики. Границы — из [ReputationThresholds]. */
    fun tier(): StandingTier = when {
        ReputationThresholds.isHostile(reputation) -> StandingTier.HOSTILE
        ReputationThresholds.isMarketBlocked(reputation) -> StandingTier.UNFRIENDLY
        ReputationThresholds.isFriendly(reputation) -> StandingTier.FRIENDLY
        else -> StandingTier.NEUTRAL
    }
}

enum class StandingTier {
    FRIENDLY, NEUTRAL, UNFRIENDLY, HOSTILE
}
