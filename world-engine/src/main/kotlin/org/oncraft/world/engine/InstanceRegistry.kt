package org.oncraft.world.engine

import org.oncraft.world.model.InstanceState
import org.oncraft.world.model.NpcOverrides
import org.oncraft.world.model.NpcState
import org.oncraft.world.model.PersistentInstance

/**
 * Реестр persistent instances. Индекс, не хранилище.
 * Строится при load из save, не сохраняется отдельно.
 */
class InstanceRegistry(
    private val instances: MutableMap<String, PersistentInstance> = mutableMapOf()
) {
    /**
     * Кеш NPC state. Lazy-загрузка из PersistentInstance.overrides.
     * Mutable edge — единственное изменяемое состояние в системе (TD-6c).
     */
    private val stateCache: MutableMap<String, NpcState> = mutableMapOf()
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

    fun remove(instanceId: String): PersistentInstance? {
        stateCache.remove(instanceId)  // TD-78: предотвращение утечки памяти
        return instances.remove(instanceId)
    }

    fun update(instance: PersistentInstance): Boolean {
        if (instance.instanceId !in instances) return false
        instances[instance.instanceId] = instance
        return true
    }

    fun size(): Int = instances.size

    /**
     * Получить NPC state из кеша.
     * Lazy-загрузка из PersistentInstance.overrides при первом обращении.
     */
    fun getState(instanceId: String): NpcState? {
        return stateCache.getOrPut(instanceId) {
            val instance = byId(instanceId) ?: return null
            NpcOverrides.parse(instance.overrides)
        }
    }

    /**
     * Обновить NPC state в кеше и пометить dirty.
     */
    fun updateState(instanceId: String, state: NpcState) {
        stateCache[instanceId] = state.markDirty()
    }

    /**
     * Flush всех dirty состояний обратно в PersistentInstance.overrides.
     * Вызывается в конце хода (после 90 тиков).
     *
     * TODO TD-78 Step 5: Добавить вызов в shutdown hook / автосейв для crash-safety.
     *                    Сейчас при крахе на 89 тике игрок теряет весь ход.
     */
    fun flushDirty() {
        stateCache.entries.removeIf { (instanceId, state) ->
            if (!state.dirty) return@removeIf false

            val instance = byId(instanceId) ?: return@removeIf true
            val newOverrides = NpcOverrides.serialize(state.clearDirty())
            update(instance.copy(overrides = newOverrides))
            false  // keep in cache
        }
    }

    /**
     * Загрузить instances из save (round-trip load).
     *
     * Очищает текущее состояние и заполняется из списка.
     * Используется при load игры для восстановления InstanceRegistry.
     */
    fun load(savedInstances: List<PersistentInstance>) {
        instances.clear()
        savedInstances.forEach { add(it) }
    }
}
