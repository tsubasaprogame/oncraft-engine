package org.oncraft.physics.jolt

/**
 * Stable handle for a vehicle in a [JoltPhysicsWorld]. The generation is bumped every time the
 * underlying slot is recycled, so a handle from a destroyed vehicle can never operate on a new
 * vehicle.
 */
data class VehicleId(
    val index: Int,
    val generation: Int,
) {
    init {
        require(index >= 0) { "VehicleId index must be non-negative" }
        require(generation >= 0) { "VehicleId generation must be non-negative" }
    }
}
