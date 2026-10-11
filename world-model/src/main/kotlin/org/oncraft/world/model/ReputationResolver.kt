package org.oncraft.world.model

import org.oncraft.faction.model.FactionRegistry

/**
 * Resolves immutable reputation inputs for an NPC actor.
 * Faction defaults are data-driven; relations remain NPC -> player overrides.
 * Missing runtime data is deliberately represented by an empty snapshot.
 */
class ReputationResolver(private val factions: FactionRegistry? = null) {
    fun snapshotFor(
        actorId: String,
        factionId: String? = null,
        relations: Map<String, NpcRelation> = emptyMap(),
    ): ReputationSnapshot {
        if (actorId.isBlank()) return ReputationSnapshot.empty(actorId = "unknown_actor")
        val faction = factionId?.let { factions?.get(it) }
        val factionReputation = if (faction == null) emptyMap()
        else mapOf(faction.id to faction.startingReputation)
        val personalReputation = relations.mapValues { (_, relation) -> relation.reputation }
        if (factionReputation.isEmpty() && personalReputation.isEmpty()) {
            return ReputationSnapshot.empty(actorId)
        }
        return ReputationSnapshot(
            actorId = actorId,
            factionReputation = factionReputation,
            personalReputation = personalReputation,
            factionSources = factionReputation.keys.associateWith { ReputationSource.CONTENT_DEFAULT },
            personalSources = personalReputation.keys.associateWith { ReputationSource.PERSONAL_RELATION }
        )
    }
}
