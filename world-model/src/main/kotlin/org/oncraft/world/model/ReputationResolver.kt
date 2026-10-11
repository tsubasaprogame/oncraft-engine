package org.oncraft.world.model

import org.oncraft.faction.model.Faction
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
        factionOpinions: Map<String, Int> = emptyMap(),
    ): ReputationSnapshot {
        if (actorId.isBlank()) return ReputationSnapshot.empty(actorId = "unknown_actor")

        val faction = factionId?.let { factions?.get(it) }
        val factionReputation = buildFactionReputation(faction, factionId, factionOpinions)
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

    /**
     * Собирает faction map:
     * 1) Явные записи из factionOpinions (prefers explicit).
     * 2) Fallback для фракций из FactionRegistry:
     *    isHostile(myFaction, other) ? -50 : 0.
     */
    private fun buildFactionReputation(
        faction: Faction?,
        factionId: String?,
        factionOpinions: Map<String, Int>,
    ): Map<String, Int> {
        if (factions == null) {
            // Нет реестра — только явные записи
            return factionOpinions.ifEmpty {
                if (faction != null) mapOf(faction.id to faction.startingReputation) else emptyMap()
            }
        }

        val result = factionOpinions.toMutableMap()

        // Fallback: заполняем отсутствующие фракции из реестра
        for (f in factions.all()) {
            if (f.id !in result) {
                result[f.id] = if (f.id == factionId) {
                    // Фракция самого NPC — startingReputation из контента
                    f.startingReputation
                } else if (faction != null && factions.isHostile(faction.id, f.id)) {
                    -50
                } else {
                    0
                }
            }
        }

        return result
    }
}
