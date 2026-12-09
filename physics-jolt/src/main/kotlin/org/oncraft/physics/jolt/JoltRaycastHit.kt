package org.oncraft.physics.jolt

/** The closest ray hit returned by [JoltPhysicsWorld.raycast]. */
data class JoltRaycastHit(
    val point: Vec3,
    val normal: Vec3,
    val distance: Float,
    val body: BodyId,
)
