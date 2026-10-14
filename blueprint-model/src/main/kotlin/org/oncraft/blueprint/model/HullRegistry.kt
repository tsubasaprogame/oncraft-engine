package org.oncraft.blueprint.model

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result

/**
 * TD-22-hull-slots: реестр hull'ов.
 * Заполняется при загрузке (FileHullSource в :slices-content).
 */
class HullRegistry {

    private val hulls = mutableMapOf<String, HullBlueprint>()

    fun register(hull: HullBlueprint) {
        hulls[hull.id] = hull
    }

    fun get(id: String): HullBlueprint? = hulls[id]

    fun require(id: String): Result<HullBlueprint> =
        hulls[id]?.let { Result.Success(it) }
            ?: Result.Failure(
                OnCraftError.BlueprintNotFound("Hull not found: $id")
            )

    fun all(): List<HullBlueprint> = hulls.values.toList()

    fun size(): Int = hulls.size

    fun clear() { hulls.clear() }
}
