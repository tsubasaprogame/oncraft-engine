package org.oncraft.animation

/**
 * A bone in a skeleton. [name] is the stable identifier, [parentIndex] refers to the skeleton's
 * original bone list, and [bindPose] is the bone's local transform in the bind pose.
 *
 * A parent index of `-1` marks a root bone.
 */
data class Bone(
    val name: String,
    val parentIndex: Int = -1,
    val bindPose: Transform = Transform.IDENTITY,
) {
    init {
        if (name.isBlank()) {
            throw AnimationException("Bone name must not be blank")
        }
        if (parentIndex < -1) {
            throw AnimationException("Bone '$name' has invalid parent index $parentIndex")
        }
    }
}
