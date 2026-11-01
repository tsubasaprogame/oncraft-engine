package org.oncraft.blueprint.model

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.entity.model.SlotType

/**
 * Реестр модулей. Заполняется при загрузке (FileModuleSource в :app).
 */
class ModuleRegistry {

    private val modules = mutableMapOf<String, ModuleBlueprint>()

    fun register(module: ModuleBlueprint) {
        modules[module.id] = module
    }

    fun get(id: String): ModuleBlueprint? = modules[id]

    fun require(id: String): Result<ModuleBlueprint> =
        modules[id]?.let { Result.Success(it) }
            ?: Result.Failure(
                OnCraftError.BlueprintNotFound("Module not found: $id")
            )

    fun all(): List<ModuleBlueprint> = modules.values.toList()

    fun byType(type: SlotType): List<ModuleBlueprint> =
        modules.values.filter { it.type == type }

    fun size(): Int = modules.size

    fun clear() { modules.clear() }
}
