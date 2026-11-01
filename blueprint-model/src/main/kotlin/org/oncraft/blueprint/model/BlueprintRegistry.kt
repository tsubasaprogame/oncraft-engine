package org.oncraft.blueprint.model

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result

/**
 * Реестр blueprint-ов. Заполняется при загрузке (:blueprint-source).
 */
class BlueprintRegistry {
    private val blueprints = mutableMapOf<String, EntityBlueprint>()

    fun register(blueprint: EntityBlueprint) {
        blueprints[blueprint.id] = blueprint
    }

    fun get(id: String): EntityBlueprint? = blueprints[id]

    fun require(id: String): Result<EntityBlueprint> =
        blueprints[id]?.let { Result.Success(it) }
            ?: Result.Failure(
                OnCraftError.BlueprintNotFound("Blueprint not found: $id")
            )

    fun all(): List<EntityBlueprint> = blueprints.values.toList()

    fun byKind(kind: BlueprintKind): List<EntityBlueprint> =
        blueprints.values.filter { it.kind == kind }

    fun byFaction(faction: String): List<EntityBlueprint> =
        blueprints.values.filter { it.faction == faction }

    fun size(): Int = blueprints.size

    fun clear() { blueprints.clear() }
}
