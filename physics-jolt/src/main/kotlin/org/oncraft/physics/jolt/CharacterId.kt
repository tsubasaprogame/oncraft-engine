package org.oncraft.physics.jolt

/**
 * Stable handle for a virtual character in a [JoltPhysicsWorld].
 *
 * Generation is bumped when the slot is recycled, so a stale handle can never
 * operate on a new character.
 */
data class CharacterId(
    val index: Int,
    val generation: Int,
) {
    init {
        require(index >= 0) { "CharacterId index must be non-negative" }
        require(generation >= 0) { "CharacterId generation must be non-negative" }
    }
}
