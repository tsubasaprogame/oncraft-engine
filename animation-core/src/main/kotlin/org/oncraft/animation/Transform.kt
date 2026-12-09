package org.oncraft.animation

/**
 * A local or world transform in the animation coordinate system. Parent and child transforms are
 * combined with [compose]: `parent.compose(child)` produces the child's transform in parent space.
 */
data class Transform(
    val translation: Vec3 = Vec3.ZERO,
    val rotation: Quat = Quat.IDENTITY,
    val scale: Vec3 = Vec3.ONE,
) {
    /**
     * Composes a child transform under this parent:
     *
     * - position: `parentTranslation + parentRotation * (parentScale * childTranslation)`
     * - rotation: `parentRotation * childRotation`
     * - scale: component-wise `parentScale * childScale`
     */
    fun compose(child: Transform): Transform {
        val scaledChildTranslation = Vec3(
            scale.x * child.translation.x,
            scale.y * child.translation.y,
            scale.z * child.translation.z,
        )
        return Transform(
            translation = translation + rotation.rotate(scaledChildTranslation),
            rotation = (rotation * child.rotation).normalized(),
            scale = Vec3(
                scale.x * child.scale.x,
                scale.y * child.scale.y,
                scale.z * child.scale.z,
            ),
        )
    }

    /** Alias for [compose], so `parent * child` reads like matrix multiplication. */
    operator fun times(child: Transform): Transform = compose(child)

    companion object {
        val IDENTITY = Transform()
    }
}
