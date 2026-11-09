package org.oncraft.physics

internal object SweptAabb {
    fun of(first: Aabb, second: Aabb): Aabb = Aabb(
        minOf(first.minX, second.minX),
        minOf(first.minY, second.minY),
        maxOf(first.maxX, second.maxX),
        maxOf(first.maxY, second.maxY),
    )

    fun overlaps(first: Aabb, second: Aabb): Boolean =
        first.minX <= second.maxX && first.maxX >= second.minX &&
            first.minY <= second.maxY && first.maxY >= second.minY
}
