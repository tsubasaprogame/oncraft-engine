package org.oncraft.race.demo

import org.oncraft.physics.jolt.PhysicsTransform3
import org.oncraft.physics.jolt.RaceCheckpoint
import org.oncraft.physics.jolt.RaceObstacle
import org.oncraft.physics.jolt.RaceTrack
import org.oncraft.physics.jolt.Vec3

/**
 * Deterministic demo venue: one flat 120 x 80 m rectangle with four boundary walls,
 * two box obstacles and four checkpoints in clockwise order.
 *
 * The layout is literal data: no clock, no random and no content bootstrap. It is
 * intentionally larger than the car so the chase camera can show the arena.
 */
object RaceDemoTrack {
    const val HALF_EXTENT_X: Float = 60f
    const val HALF_EXTENT_Z: Float = 40f
    const val WALL_HEIGHT: Float = 1.5f
    const val WALL_THICKNESS: Float = 0.5f

    fun create(): RaceTrack = RaceTrack(
        name = "race-demo-rectangle",
        startPose = PhysicsTransform3(Vec3(0f, 1.15f, -30f)),
        arenaHalfExtentX = HALF_EXTENT_X,
        arenaHalfExtentZ = HALF_EXTENT_Z,
        wallHeight = WALL_HEIGHT,
        wallThickness = WALL_THICKNESS,
        obstacles = listOf(
            RaceObstacle(
                center = Vec3(26f, 1f, 8f),
                halfExtents = Vec3(3f, 1f, 3f),
            ),
            RaceObstacle(
                center = Vec3(-26f, 1f, -8f),
                halfExtents = Vec3(3f, 1f, 3f),
            ),
        ),
        checkpoints = listOf(
            RaceCheckpoint("east", Vec3(45f, 1f, 0f), order = 0),
            RaceCheckpoint("north", Vec3(0f, 1f, 30f), order = 1),
            RaceCheckpoint("west", Vec3(-45f, 1f, 0f), order = 2),
            RaceCheckpoint("south", Vec3(0f, 1f, -30f), order = 3),
        ),
    )
}
