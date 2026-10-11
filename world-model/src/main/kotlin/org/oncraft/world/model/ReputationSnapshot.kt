package org.oncraft.world.model

import com.fasterxml.jackson.annotation.JsonProperty

/**
 * Immutable reputation inputs for one actor.
 * Values are intentionally kept separate for faction and personal relations;
 * resolution and persistence integration are implemented in later TD-80 phases.
 */
data class ReputationSnapshot(
    @JsonProperty("actorId") val actorId: String,
    @JsonProperty("factionReputation") val factionReputation: Map<String, Int> = emptyMap(),
    @JsonProperty("personalReputation") val personalReputation: Map<String, Int> = emptyMap(),
    /** Provenance parallel to reputation values; absent entries are backwards-compatible. */
    @JsonProperty("factionSources") val factionSources: Map<String, ReputationSource> = emptyMap(),
    @JsonProperty("personalSources") val personalSources: Map<String, ReputationSource> = emptyMap()
) {
    init {
        require(actorId.isNotBlank()) { "actorId must not be blank" }
        require(factionReputation.values.all { it in MIN_VALUE..MAX_VALUE }) {
            "faction reputation must be in [$MIN_VALUE, $MAX_VALUE]"
        }
        require(personalReputation.values.all { it in MIN_VALUE..MAX_VALUE }) {
            "personal reputation must be in [$MIN_VALUE, $MAX_VALUE]"
        }
    }

    fun factionSourceFor(key: String): ReputationSource =
        factionSources[key] ?: ReputationSource.CONTENT_DEFAULT

    fun personalSourceFor(key: String): ReputationSource =
        personalSources[key] ?: ReputationSource.PERSONAL_RELATION

    companion object {
        const val MIN_VALUE: Int = -100
        const val MAX_VALUE: Int = 100

        fun empty(actorId: String = "unknown_actor"): ReputationSnapshot =
            ReputationSnapshot(actorId = actorId)
    }
}

enum class ReputationSource(val debugLabel: String) {
    CONTENT_DEFAULT("content default"),
    FACTION_RELATION("faction relation"),
    PERSONAL_RELATION("personal relation")
}
