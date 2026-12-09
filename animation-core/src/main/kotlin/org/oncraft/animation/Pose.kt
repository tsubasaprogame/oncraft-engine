package org.oncraft.animation

/**
 * A local + world pose for every bone in a skeleton, in the skeleton's original bone order.
 */
data class Pose(
    val local: List<Transform>,
    val world: List<Transform>,
) {
    init {
        if (local.size != world.size) {
            throw AnimationException(
                "Pose local and world transform counts differ: ${local.size} != ${world.size}",
            )
        }
    }

    operator fun get(index: Int): Transform = world[index]

    fun localTransform(index: Int): Transform = local[index]

    fun worldTransform(index: Int): Transform = world[index]
}
