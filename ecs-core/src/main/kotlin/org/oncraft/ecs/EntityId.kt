package org.oncraft.ecs

/**
 * Stable handle to an entity in an [EcsWorld].
 *
 * An id is a pair of an index and a generation. The index selects a slot in
 * the world; the generation distinguishes successive users of that slot. When
 * an entity is destroyed its generation is incremented, so an old handle is
 * rejected even after the slot is reused.
 *
 * Ordering is by [index] and then [generation]. It is stable and does not
 * depend on hashing or wall clock.
 */
data class EntityId(
    val index: Int,
    val generation: Int,
) : Comparable<EntityId> {

    init {
        require(index >= 0) { "Entity index must be non-negative, got $index" }
        require(generation >= 0) { "Entity generation must be non-negative, got $generation" }
    }

    override fun compareTo(other: EntityId): Int {
        val byIndex = index.compareTo(other.index)
        return if (byIndex != 0) byIndex else generation.compareTo(other.generation)
    }

    override fun toString(): String = "EntityId($index:$generation)"
}
