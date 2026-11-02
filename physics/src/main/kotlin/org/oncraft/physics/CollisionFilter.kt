package org.oncraft.physics

data class CollisionFilter(
    val categoryBits: Int = 1,
    val maskBits: Int = -1,
) {
    fun collidesWith(other: CollisionFilter): Boolean =
        categoryBits and other.maskBits != 0 && other.categoryBits and maskBits != 0
}
