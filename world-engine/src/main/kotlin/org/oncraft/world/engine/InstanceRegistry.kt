package org.oncraft.world.engine

import org.oncraft.world.model.InstanceState
import org.oncraft.world.model.PersistentInstance

/**
 * Реестр persistent instances. Индекс, не хранилище.
 * Строится при load из save, не сохраняется отдельно.
 */
class InstanceRegistry(
    private val instances: MutableMap<String, PersistentInstance> = mutableMapOf()
) {
    fun all(): List<PersistentInstance> = instances.values.toList()

    fun byId(id: String): PersistentInstance? = instances[id]

    fun byBlueprint(blueprintId: String): List<PersistentInstance> =
        instances.values.filter { it.blueprintId == blueprintId }

    fun byFaction(factionId: String): List<PersistentInstance> =
        instances.values.filter { it.factionId == factionId }

    fun alive(): List<PersistentInstance> =
        instances.values.filter { it.state == InstanceState.ALIVE }

    fun add(instance: PersistentInstance) {
        instances[instance.instanceId] = instance
    }

    fun remove(instanceId: String): PersistentInstance? =
        instances.remove(instanceId)

    fun update(instance: PersistentInstance): Boolean {
        if (instance.instanceId !in instances) return false
        instances[instance.instanceId] = instance
        return true
    }

    fun size(): Int = instances.size
}
