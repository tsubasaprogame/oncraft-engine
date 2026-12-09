package org.oncraft.physics.jolt

/** A finite 3D rigid transform: position in metres and a unit quaternion rotation. */
data class PhysicsTransform3(
    val position: Vec3 = Vec3.ZERO,
    val rotation: Quat = Quat.IDENTITY,
) {
    init {
        // Components are already finite-checked by Vec3/Quat. Keep this init explicit so a
        // future non-value representation cannot accidentally bypass validation.
        require(position.x.isFinite() && position.y.isFinite() && position.z.isFinite()) {
            "Transform position must be finite"
        }
        require(rotation.x.isFinite() && rotation.y.isFinite() && rotation.z.isFinite() && rotation.w.isFinite()) {
            "Transform rotation must be finite"
        }
    }

    companion object {
        val IDENTITY = PhysicsTransform3()
    }
}
