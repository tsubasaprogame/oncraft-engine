package org.oncraft.fps

import org.oncraft.physics.jolt.BodyId
import org.oncraft.physics.jolt.Vec3

/** One hitscan shot, used for tracer rendering and diagnostics. */
data class FpsShot(
    val tick: Long,
    val from: Vec3,
    val to: Vec3,
    val hitBody: BodyId?,
    val hitTargetId: String?,
    val damage: Int,
)

/** A shootable target. The body stays alive after the target dies. */
data class FpsTarget(
    val id: String,
    val body: BodyId,
    val position: Vec3,
    val radius: Float,
    val halfHeight: Float,
    val health: Int,
    val maxHealth: Int,
) {
    val alive: Boolean get() = health > 0
}

/** Static arena geometry, described in physics terms so the renderer can map it. */
enum class FpsPartKind { FLOOR, WALL, CRATE, OBSTACLE }

enum class FpsPartShape { BOX, CAPSULE, SPHERE }

data class FpsArenaPart(
    val id: String,
    val kind: FpsPartKind,
    val shape: FpsPartShape,
    val position: Vec3,
    val halfExtents: Vec3 = Vec3(0.5f, 0.5f, 0.5f),
    val radius: Float = 0.5f,
    val halfHeight: Float = 0.5f,
)
