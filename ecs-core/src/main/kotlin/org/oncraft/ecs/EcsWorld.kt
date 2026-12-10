package org.oncraft.ecs

import java.util.LinkedHashMap
import java.util.TreeMap
import java.util.TreeSet

/**
 * Deterministic entity/component store.
 *
 * ## Entities
 *
 * Indices are allocated sequentially from zero. Destroyed indices are kept in
 * a sorted free set and reused lowest-first, so creation order is reproducible
 * for the same sequence of calls. Every reuse increments the generation of the
 * slot; stale handles are rejected without touching the new occupant.
 *
 * ## Components
 *
 * Components are stored per [ComponentKey] in a [TreeMap] keyed by entity
 * index. Iteration over a key is therefore index-ascending and does not depend
 * on hashing. Adding an existing key replaces the previous value.
 *
 * ## Queries
 *
 * [query] and [forEach] materialize a sorted snapshot of matching entity ids.
 * Component changes during [forEach] are safe; the snapshot itself is not
 * affected. If an entity is destroyed directly during iteration, later
 * callbacks skip it.
 *
 * All methods are single-threaded. The world is not thread-safe and never
 * consults wall clock, `Random` or the JVM identity hash code.
 */
class EcsWorld {

    private val generations = ArrayList<Int>()
    private val alive = ArrayList<Boolean>()
    private val reserved = ArrayList<Boolean>()
    private val freeIndices = TreeSet<Int>()
    private val storages = LinkedHashMap<ComponentKey<*>, ComponentStorage>()

    /** Number of currently alive entities. */
    var aliveCount: Int = 0
        private set

    /** Creates an entity in the lowest free index, or at the end of the world. */
    fun create(): EntityId {
        if (freeIndices.isNotEmpty()) {
            val index = freeIndices.pollFirst()
            alive[index] = true
            reserved[index] = false
            aliveCount++
            return EntityId(index, generations[index])
        }
        val index = generations.size
        generations.add(0)
        alive.add(true)
        reserved.add(false)
        aliveCount++
        return EntityId(index, 0)
    }

    /**
     * Destroys [entity] and every component attached to it.
     *
     * Returns `false` for a dead or stale handle and performs no mutation in
     * that case. On success the slot generation is incremented and the index
     * is returned to the deterministic free set.
     */
    fun destroy(entity: EntityId): Boolean {
        if (!isAlive(entity)) return false
        val index = entity.index
        alive[index] = false
        aliveCount--
        for (storage in storages.values) {
            storage.values.remove(index)
        }
        advanceGenerationOrRetire(index, entity.generation)
        return true
    }

    /** True when [entity] addresses the current occupant of its slot. */
    fun isAlive(entity: EntityId): Boolean {
        if (entity.index !in generations.indices) return false
        return alive[entity.index] && generations[entity.index] == entity.generation
    }

    /**
     * Adds or replaces [component] under [key].
     *
     * @throws EcsException [EcsErrorCode.DEAD_ENTITY] when [entity] is stale.
     * @throws EcsException [EcsErrorCode.INVALID_COMPONENT] when the runtime
     *   type of [component] does not match [key].
     */
    fun <T : Any> add(entity: EntityId, key: ComponentKey<T>, component: T) {
        addUnchecked(entity, key, component)
    }

    /** Returns the component for [key], or `null` when the entity has none. */
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> get(entity: EntityId, key: ComponentKey<T>): T? {
        ensureAlive(entity)
        return storages[key]?.values?.get(entity.index) as T?
    }

    /**
     * Returns the component for [key] or throws when it is missing.
     *
     * @throws EcsException [EcsErrorCode.DEAD_ENTITY] for a stale handle.
     * @throws EcsException [EcsErrorCode.MISSING_COMPONENT] when the entity is
     *   alive but has no component for [key].
     */
    fun <T : Any> require(entity: EntityId, key: ComponentKey<T>): T =
        get(entity, key) ?: throw EcsException(
            EcsErrorCode.MISSING_COMPONENT,
            "Entity $entity has no component '${key.name}'",
        )

    /** Removes and returns the component for [key], or `null` when absent. */
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> remove(entity: EntityId, key: ComponentKey<T>): T? {
        ensureAlive(entity)
        return storages[key]?.values?.remove(entity.index) as T?
    }

    /** True when the alive entity has a component for [key]. */
    fun <T : Any> has(entity: EntityId, key: ComponentKey<T>): Boolean {
        ensureAlive(entity)
        return storages[key]?.values?.containsKey(entity.index) == true
    }

    /** Number of entities that currently have a component for [key]. */
    fun componentCount(key: ComponentKey<*>): Int = storages[key]?.values?.size ?: 0

    /**
     * Every component key that has ever been used in this world, sorted by the
     * stable [ComponentKey.name].
     *
     * A key whose components were all removed stays listed until the world is
     * discarded; snapshot writers should skip keys with a zero
     * [componentCount]. The result is a detached list.
     */
    fun componentKeys(): List<ComponentKey<*>> = storages.keys.sortedBy { it.name }

    /**
     * Invokes [action] for every component stored under [key], in ascending
     * entity-index order.
     *
     * The `(entity, value)` pairs are captured before the first callback, so
     * adding, replacing or removing components during the walk is safe and does
     * not change the current snapshot. An entity destroyed before its turn is
     * skipped. Stored values are passed as-is (not deep-copied); components are
     * expected to be treated as immutable values.
     */
    fun <T : Any> forEachComponent(key: ComponentKey<T>, action: (EntityId, T) -> Unit) {
        val storage = storages[key] ?: return
        if (storage.values.isEmpty()) return

        val snapshot = ArrayList<Pair<EntityId, T>>(storage.values.size)
        for ((index, value) in storage.values) {
            if (index !in alive.indices || !alive[index]) continue
            @Suppress("UNCHECKED_CAST")
            snapshot += EntityId(index, generations[index]) to (value as T)
        }
        for ((entity, value) in snapshot) {
            if (isAlive(entity)) action(entity, value)
        }
    }

    /**
     * Number of entity slots ever allocated, including alive, reserved, free and
     * retired slots. Equal to the next index appended by [create].
     */
    fun slotCount(): Int = generations.size

    /**
     * Detached snapshot of the deterministic free set, ordered by index.
     *
     * Free slots are destroyed slots waiting for reuse by [create]. Reserved
     * slots (pending [EcsCommands.spawn] commands) are not free. Slots retired at
     * `Int.MAX_VALUE` are not free either.
     */
    fun freeSlots(): List<EntityId> = freeIndices.map { EntityId(it, generations[it]) }

    /**
     * Restores one alive entity at exactly [entity]'s index and generation.
     *
     * This is the snapshot/restore primitive, not a normal allocation path: it
     * does not consult the free set for an id, it restores the caller's exact
     * value. Missing intermediate slots are created as non-free dead slots.
     *
     * Returns `false` and mutates nothing when the index already holds an alive
     * or reserved entity. A dead/free slot may be promoted to alive at the given
     * generation; the index is removed from the free set. [aliveCount] increases
     * by one on success. Later [destroy] still advances the generation normally.
     */
    fun restoreEntity(entity: EntityId): Boolean {
        if (!canRestoreSlot(entity)) return false
        ensureSlotCapacity(entity.index)
        generations[entity.index] = entity.generation
        alive[entity.index] = true
        reserved[entity.index] = false
        freeIndices.remove(entity.index)
        aliveCount++
        return true
    }

    /**
     * Restores one destroyed/free slot at exactly [entity]'s index and
     * generation, without making it alive.
     *
     * Returns `false` and mutates nothing when the index already holds an alive
     * or reserved entity. A generation of `Int.MAX_VALUE` restores a retired
     * slot (not reusable); any other generation puts the index into the free set
     * so [create] reuses it with exactly that generation. [aliveCount] is not
     * changed.
     */
    fun restoreFreeSlot(entity: EntityId): Boolean {
        if (!canRestoreSlot(entity)) return false
        ensureSlotCapacity(entity.index)
        generations[entity.index] = entity.generation
        alive[entity.index] = false
        reserved[entity.index] = false
        if (entity.generation == Int.MAX_VALUE) {
            freeIndices.remove(entity.index)
        } else {
            freeIndices.add(entity.index)
        }
        return true
    }

    /**
     * Snapshot of every alive entity, ordered by entity index.
     *
     * The result is detached: later world mutations do not change it.
     */
    fun entities(): List<EntityId> {
        if (aliveCount == 0) return emptyList()
        val result = ArrayList<EntityId>(aliveCount)
        for (index in generations.indices) {
            if (alive[index]) result += EntityId(index, generations[index])
        }
        return result
    }

    /**
     * Returns a sorted snapshot of entities that have every key in [include]
     * and no key in [exclude].
     *
     * The scan starts from the smallest component storage among [include], so
     * a normal query is proportional to the smallest matching set, not to the
     * whole world. Exclude wins when the same key appears in both sets.
     *
     * @throws EcsException [EcsErrorCode.INVALID_QUERY] when [include] is
     *   empty. Use [entities] when a full scan is really intended.
     */
    fun query(
        include: Set<ComponentKey<*>>,
        exclude: Set<ComponentKey<*>> = emptySet(),
    ): List<EntityId> {
        if (include.isEmpty()) {
            throw EcsException(
                EcsErrorCode.INVALID_QUERY,
                "Query include set must not be empty; use entities() for a full scan",
            )
        }

        var candidate: ComponentStorage? = null
        val includeStorages = ArrayList<ComponentStorage>(include.size)
        for (key in include) {
            val storage = storages[key] ?: return emptyList()
            includeStorages += storage
            if (candidate == null || storage.values.size < candidate.values.size) {
                candidate = storage
            }
        }
        val values = candidate!!.values
        if (values.isEmpty()) return emptyList()

        val result = ArrayList<EntityId>()
        for (index in values.keys) {
            if (index !in alive.indices || !alive[index]) continue
            val matchesInclude = includeStorages.all { storage ->
                storage.values.containsKey(index)
            }
            if (!matchesInclude) continue
            val matchesExclude = exclude.any { key ->
                storages[key]?.values?.containsKey(index) == true
            }
            if (matchesExclude) continue
            result += EntityId(index, generations[index])
        }
        return result
    }

    /**
     * Invokes [action] for every entity matching [include] and [exclude].
     *
     * Matching ids are captured before the first callback, in entity-index
     * order. Adding or removing components inside [action] is safe and does not
     * change the current snapshot. An entity destroyed directly during the
     * walk is skipped if its turn has not arrived yet.
     *
     * @throws EcsException [EcsErrorCode.INVALID_QUERY] when [include] is
     *   empty.
     */
    fun forEach(
        include: Set<ComponentKey<*>>,
        exclude: Set<ComponentKey<*>> = emptySet(),
        action: (EntityId) -> Unit,
    ) {
        val snapshot = query(include, exclude)
        for (entity in snapshot) {
            if (isAlive(entity)) action(entity)
        }
    }

    /** World-level diagnostics; system ids are added by [EcsRunner.stats]. */
    fun stats(): EcsWorldStats = stats(emptyList())

    /** Creates a command buffer bound to this world. */
    fun commands(): EcsCommands = EcsCommands(this)

    /**
     * Applies every pending command from [commands] in FIFO order.
     *
     * @return number of applied commands.
     * @throws EcsException [EcsErrorCode.INVALID_COMMAND] when [commands] is
     *   bound to another world.
     */
    fun flush(commands: EcsCommands): Int {
        if (commands.world !== this) {
            throw EcsException(
                EcsErrorCode.INVALID_COMMAND,
                "Command buffer belongs to a different EcsWorld",
            )
        }
        return commands.applyPending()
    }

    // --- internal command/reservation boundary -------------------------------

    /**
     * Reserves the next deterministic entity id without making it alive.
     *
     * Used by [EcsCommands.spawn]: the returned handle is stable and can be
     * referenced by later commands, but [isAlive] stays false until the create
     * command is applied at a flush boundary.
     */
    internal fun reserve(): EntityId {
        val index: Int
        if (freeIndices.isNotEmpty()) {
            index = freeIndices.pollFirst()
        } else {
            index = generations.size
            generations.add(0)
            alive.add(false)
            reserved.add(false)
        }
        reserved[index] = true
        return EntityId(index, generations[index])
    }

    internal fun commitReservation(entity: EntityId) {
        if (!isReserved(entity)) {
            throw EcsException(
                EcsErrorCode.INVALID_ENTITY,
                "Entity $entity is not a live reservation",
            )
        }
        reserved[entity.index] = false
        alive[entity.index] = true
        aliveCount++
    }

    /**
     * Releases an unused reservation and invalidates its handle by advancing
     * the slot generation. The index returns to the free set unless retired.
     *
     * Returns `false` when [entity] is no longer a live reservation; this keeps
     * [EcsCommands.clear] total even after a partially failed flush.
     */
    internal fun cancelReservation(entity: EntityId): Boolean {
        if (!isReserved(entity)) return false
        reserved[entity.index] = false
        advanceGenerationOrRetire(entity.index, entity.generation)
        return true
    }

    internal fun addUnchecked(entity: EntityId, key: ComponentKey<*>, component: Any) {
        ensureAlive(entity)
        validateComponent(key, component)
        storages.getOrPut(key) { ComponentStorage() }.values[entity.index] = component
    }

    internal fun removeUnchecked(entity: EntityId, key: ComponentKey<*>): Any? {
        ensureAlive(entity)
        return storages[key]?.values?.remove(entity.index)
    }

    internal fun stats(systemIds: List<String>): EcsWorldStats {
        val counts = storages.entries
            .mapNotNull { (key, storage) ->
                val count = storage.values.size
                if (count == 0) null else EcsComponentCount(key.name, count)
            }
            .sortedWith(compareBy({ it.key }, { it.count }))
        return EcsWorldStats(
            aliveEntities = aliveCount,
            componentCounts = counts,
            registeredSystems = systemIds.toList(),
        )
    }

    /** True when [entity]'s slot is absent or currently dead and unreserved. */
    private fun canRestoreSlot(entity: EntityId): Boolean {
        if (entity.index !in generations.indices) return true
        return !alive[entity.index] && !reserved[entity.index]
    }

    /** Grows the slot table so [index] is addressable; gaps are dead, non-free slots. */
    private fun ensureSlotCapacity(index: Int) {
        while (generations.size <= index) {
            generations.add(0)
            alive.add(false)
            reserved.add(false)
        }
    }

    /**
     * Advances the slot generation and returns the index to the free set.
     *
     * A slot at `Int.MAX_VALUE` is retired instead of wrapping into a negative
     * generation. A slot at `Int.MAX_VALUE - 1` is retired too: promoting it to
     * `Int.MAX_VALUE` and adding it to the free set would make [freeSlots]
     * expose a retired generation that [restoreFreeSlot] and the snapshot codec
     * intentionally reject. This is unreachable in practice, but keeps the
     * free-set invariant exact.
     */
    private fun advanceGenerationOrRetire(index: Int, generation: Int) {
        if (generation >= Int.MAX_VALUE - 1) {
            generations[index] = Int.MAX_VALUE
            freeIndices.remove(index)
            return
        }
        generations[index] = generation + 1
        freeIndices.add(index)
    }

    private fun ensureAlive(entity: EntityId) {
        if (!isAlive(entity)) {
            throw EcsException(EcsErrorCode.DEAD_ENTITY, "Entity $entity is not alive")
        }
    }

    private fun isReserved(entity: EntityId): Boolean {
        if (entity.index !in generations.indices) return false
        return reserved[entity.index] && !alive[entity.index] &&
            generations[entity.index] == entity.generation
    }

    private fun validateComponent(key: ComponentKey<*>, component: Any) {
        if (!key.type.java.isInstance(component)) {
            throw EcsException(
                EcsErrorCode.INVALID_COMPONENT,
                "Component for key '${key.name}' must be ${key.type.java.name}, " +
                    "got ${component.javaClass.name}",
            )
        }
    }

    /** Sorted-by-index storage for one component key. */
    private class ComponentStorage {
        val values = TreeMap<Int, Any>()
    }
}
