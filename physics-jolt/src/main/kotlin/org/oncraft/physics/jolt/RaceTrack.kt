package org.oncraft.physics.jolt

import kotlin.math.abs

/** Trigger volume of a race checkpoint. Checkpoint boxes are axis-aligned. */
sealed interface RaceCheckpointTrigger {
    data class Sphere(val radius: Float) : RaceCheckpointTrigger {
        init {
            require(radius.isFinite() && radius > 0f) {
                "Checkpoint radius must be finite and positive"
            }
        }
    }

    data class Box(val halfExtents: Vec3) : RaceCheckpointTrigger {
        init {
            require(halfExtents.x > 0f && halfExtents.y > 0f && halfExtents.z > 0f) {
                "Checkpoint half-extents must be positive"
            }
        }
    }
}

/**
 * A checkpoint in a [RaceTrack].
 *
 * @param id stable identifier, unique within the track
 * @param position centre of the trigger volume
 * @param order zero-based order in which checkpoints must be passed; unique within the track
 * @param trigger sphere or axis-aligned box around [position]
 */
data class RaceCheckpoint(
    val id: String,
    val position: Vec3,
    val order: Int,
    val trigger: RaceCheckpointTrigger = RaceCheckpointTrigger.Sphere(6f),
) {
    init {
        require(id.isNotBlank()) { "Checkpoint id must not be blank" }
        require(order >= 0) { "Checkpoint order must be non-negative" }
    }

    /** Tests whether a world-space point (normally the chassis centre) is inside the trigger. */
    fun contains(point: Vec3): Boolean {
        val offset = point - position
        return when (val shape = trigger) {
            is RaceCheckpointTrigger.Sphere -> offset.lengthSquared() <= shape.radius * shape.radius
            is RaceCheckpointTrigger.Box ->
                abs(offset.x) <= shape.halfExtents.x &&
                    abs(offset.y) <= shape.halfExtents.y &&
                    abs(offset.z) <= shape.halfExtents.z
        }
    }
}

/** A static box obstacle inside a race track. */
data class RaceObstacle(
    val center: Vec3,
    val halfExtents: Vec3,
    val friction: Float = 0.5f,
) {
    init {
        require(halfExtents.x > 0f && halfExtents.y > 0f && halfExtents.z > 0f) {
            "Obstacle half-extents must be positive"
        }
        require(friction.isFinite() && friction >= 0f) {
            "Obstacle friction must be finite and non-negative"
        }
    }
}

/** Native bodies created for a [RaceTrack]. */
class RaceTrackInstance internal constructor(
    val ground: BodyId,
    val walls: List<BodyId>,
    val obstacles: List<BodyId>,
    val road: BodyId? = null,
) {
    val bodies: List<BodyId>
        get() = listOfNotNull(ground, road) + walls + obstacles
}

/**
 * A deterministic race venue: an infinite ground plane (or a [JoltShape.HeightField] terrain
 * when [terrain] is set), four boundary walls (omitted with a terrain), and an optional list of
 * static box obstacles and checkpoints.
 *
 * An optional [roadMesh] adds static triangle-mesh colliders (for example elevated road ribbons
 * that do not follow the terrain height field).
 *
 * Nothing in this class uses randomness or wall-clock time. The default track is a 120 m x
 * 80 m arena with a start pose on its south edge and four checkpoints in clockwise order.
 * Terrain tracks use the height field samples for collision and leave the arena walls empty.
 */
data class RaceTrack(
    val name: String = "default-arena",
    val startPose: PhysicsTransform3 = PhysicsTransform3(Vec3(0f, 1.15f, -30f)),
    val arenaHalfExtentX: Float = 60f,
    val arenaHalfExtentZ: Float = 40f,
    val wallHeight: Float = 1.5f,
    val wallThickness: Float = 0.5f,
    val groundFriction: Float = 1.0f,
    val wallFriction: Float = 0.4f,
    /** Optional terrain height field replacing the flat ground plane and arena walls. */
    val terrain: JoltShape.HeightField? = null,
    val terrainFriction: Float = 0.9f,
    /** Optional elevated road mesh collider resting above or beside the ground. */
    val roadMesh: JoltShape.TriangleMesh? = null,
    val roadFriction: Float = 0.9f,
    val obstacles: List<RaceObstacle> = emptyList(),
    val checkpoints: List<RaceCheckpoint> = defaultCheckpoints(),
) {
    init {
        require(name.isNotBlank()) { "Track name must not be blank" }
        require(arenaHalfExtentX.isFinite() && arenaHalfExtentX > 0f) {
            "Arena half-extent X must be finite and positive"
        }
        require(arenaHalfExtentZ.isFinite() && arenaHalfExtentZ > 0f) {
            "Arena half-extent Z must be finite and positive"
        }
        require(wallHeight.isFinite() && wallHeight > 0f) {
            "Wall height must be finite and positive"
        }
        require(wallThickness.isFinite() && wallThickness > 0f) {
            "Wall thickness must be finite and positive"
        }
        require(groundFriction.isFinite() && groundFriction >= 0f) {
            "Ground friction must be finite and non-negative"
        }
        require(wallFriction.isFinite() && wallFriction >= 0f) {
            "Wall friction must be finite and non-negative"
        }
        require(terrainFriction.isFinite() && terrainFriction >= 0f) {
            "Terrain friction must be finite and non-negative"
        }
        require(roadFriction.isFinite() && roadFriction >= 0f) {
            "Road friction must be finite and non-negative"
        }
        require(checkpoints.map { it.id }.toSet().size == checkpoints.size) {
            "Checkpoint ids must be unique"
        }
        require(checkpoints.map { it.order }.toSet().size == checkpoints.size) {
            "Checkpoint orders must be unique"
        }
    }

    /** Checkpoints sorted by [RaceCheckpoint.order]. */
    val orderedCheckpoints: List<RaceCheckpoint> = checkpoints.sortedBy { it.order }

    internal fun build(world: JoltPhysicsWorld): RaceTrackInstance {
        val groundShape = terrain ?: JoltShape.Plane()
        val ground = world.createBody(
            JoltBodyDef(
                shape = groundShape,
                type = JoltBodyType.STATIC,
                material = PhysicsMaterial3(
                    friction = if (terrain != null) terrainFriction else groundFriction,
                ),
                filter = RaceCollisionLayers.GROUND_FILTER,
            ),
        )

        val road = roadMesh?.let { mesh ->
            world.createBody(
                JoltBodyDef(
                    shape = mesh,
                    type = JoltBodyType.STATIC,
                    material = PhysicsMaterial3(friction = roadFriction),
                    filter = RaceCollisionLayers.GROUND_FILTER,
                ),
            )
        }

        val walls = if (terrain != null) {
            emptyList()
        } else {
            val longHalf = arenaHalfExtentZ + 2f * wallThickness
            val wideHalf = arenaHalfExtentX + 2f * wallThickness
            val halfHeight = wallHeight / 2f
            listOf(
                createStaticBox(
                    world,
                    center = Vec3(arenaHalfExtentX + wallThickness, halfHeight, 0f),
                    halfExtents = Vec3(wallThickness, halfHeight, longHalf),
                ),
                createStaticBox(
                    world,
                    center = Vec3(-arenaHalfExtentX - wallThickness, halfHeight, 0f),
                    halfExtents = Vec3(wallThickness, halfHeight, longHalf),
                ),
                createStaticBox(
                    world,
                    center = Vec3(0f, halfHeight, arenaHalfExtentZ + wallThickness),
                    halfExtents = Vec3(wideHalf, halfHeight, wallThickness),
                ),
                createStaticBox(
                    world,
                    center = Vec3(0f, halfHeight, -arenaHalfExtentZ - wallThickness),
                    halfExtents = Vec3(wideHalf, halfHeight, wallThickness),
                ),
            )
        }

        val obstacleBodies = obstacles.map { obstacle ->
            createStaticBox(world, obstacle.center, obstacle.halfExtents, obstacle.friction)
        }

        return RaceTrackInstance(ground = ground, walls = walls, obstacles = obstacleBodies, road = road)
    }

    private fun createStaticBox(
        world: JoltPhysicsWorld,
        center: Vec3,
        halfExtents: Vec3,
        friction: Float = wallFriction,
    ): BodyId = world.createBody(
        JoltBodyDef(
            shape = JoltShape.Box(halfExtents),
            type = JoltBodyType.STATIC,
            transform = PhysicsTransform3(center),
            material = PhysicsMaterial3(friction = friction),
            filter = RaceCollisionLayers.OBSTACLE_FILTER,
        ),
    )

    companion object {
        fun defaultCheckpoints(): List<RaceCheckpoint> = listOf(
            RaceCheckpoint("east", Vec3(45f, 1f, 0f), order = 0),
            RaceCheckpoint("north", Vec3(0f, 1f, 30f), order = 1),
            RaceCheckpoint("west", Vec3(-45f, 1f, 0f), order = 2),
            RaceCheckpoint("south", Vec3(0f, 1f, -30f), order = 3),
        )
    }
}
