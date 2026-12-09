package org.oncraft.physics.jolt

/**
 * Collision layers used by [RaceTrack] and [RaceSimulation].
 *
 * The car layer deliberately does not include itself in its mask, so the car never collides
 * with its own chassis (Jolt models wheels as casts, not bodies) or with another car. Ground
 * and obstacle layers include the car; the car includes both.
 */
object RaceCollisionLayers {
    const val GROUND: Int = 0
    const val OBSTACLE: Int = 1
    const val CAR: Int = 2

    const val GROUND_BIT: Int = 1 shl GROUND
    const val OBSTACLE_BIT: Int = 1 shl OBSTACLE
    const val CAR_BIT: Int = 1 shl CAR

    /** Mask for raycasts that should see drivable surfaces and walls. */
    const val DRIVABLE_MASK: Int = GROUND_BIT or OBSTACLE_BIT

    val GROUND_FILTER: CollisionFilter3 =
        CollisionFilter3(layer = GROUND, mask = CAR_BIT or OBSTACLE_BIT)

    val OBSTACLE_FILTER: CollisionFilter3 =
        CollisionFilter3(layer = OBSTACLE, mask = CAR_BIT or GROUND_BIT)

    val CAR_FILTER: CollisionFilter3 =
        CollisionFilter3(layer = CAR, mask = GROUND_BIT or OBSTACLE_BIT)
}
