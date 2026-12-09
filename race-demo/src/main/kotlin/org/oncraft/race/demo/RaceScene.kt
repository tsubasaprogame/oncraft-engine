package org.oncraft.race.demo

import org.oncraft.physics.jolt.Quat
import org.oncraft.physics.jolt.RaceSnapshot
import org.oncraft.physics.jolt.RaceTrack
import org.oncraft.physics.jolt.Vec3
import org.oncraft.render.api.RenderCamera
import org.oncraft.render.api.RenderCameraMode
import org.oncraft.render.api.RenderColor
import org.oncraft.render.api.RenderEntity
import org.oncraft.render.api.RenderMeshKind
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderVector3
import org.oncraft.render.api.RenderWorldPhase
import org.oncraft.render.api.RENDER_SCHEMA_VERSION

/** Car pose derived from the authoritative physics snapshot. */
data class RaceCarPose(
    val position: Vec3,
    val rotation: EulerYXZ,
    /** Unit world-space forward vector (local +Z). */
    val forward: Vec3,
    /** Speed magnitude in metres per second. */
    val speed: Float,
)

/**
 * Maps a [RaceSnapshot] onto the additive entity/camera channel of [RenderSnapshot].
 *
 * The entity list is built in a fixed order (ground, walls, obstacles, checkpoints, car) and
 * never uses randomness. The native client also sorts entities by id, so the published order is
 * deterministic twice over.
 */
class RaceScene(private val track: RaceTrack) {

    fun carPose(race: RaceSnapshot): RaceCarPose {
        val transform = race.carTransform
        return RaceCarPose(
            position = transform.position,
            rotation = quatToEulerYXZ(transform.rotation),
            forward = transform.rotation.forwardDirection(),
            speed = race.speed,
        )
    }

    fun snapshot(sequence: Long, tick: Long, race: RaceSnapshot): RenderSnapshot {
        val pose = carPose(race)
        return RenderSnapshot(
            schemaVersion = RENDER_SCHEMA_VERSION,
            sequence = sequence,
            tick = tick,
            systemId = SYSTEM_ID,
            worldPhase = RenderWorldPhase.RESOLVING,
            ships = emptyList(),
            bodies = emptyList(),
            entities = buildEntities(race.nextCheckpointIndex, pose),
            camera = CHASE_CAMERA,
        )
    }

    private fun buildEntities(nextCheckpointIndex: Int, pose: RaceCarPose): List<RenderEntity> {
        val entities = ArrayList<RenderEntity>()
        entities += ground()
        entities += walls()
        entities += obstacles()
        entities += checkpoints(nextCheckpointIndex)
        entities += car(pose)
        return entities
    }

    private fun ground(): RenderEntity = box(
        id = "ground",
        position = Vec3(0f, -0.1f, 0f),
        scale = Vec3(track.arenaHalfExtentX * 2f, 0.2f, track.arenaHalfExtentZ * 2f),
        color = RenderColor(r = 0.16f, g = 0.20f, b = 0.18f),
        roughness = 0.95f,
        layer = "track",
    )

    private fun walls(): List<RenderEntity> {
        val thickness = track.wallThickness
        val halfHeight = track.wallHeight / 2f
        val longHalf = track.arenaHalfExtentZ + 2f * thickness
        val wideHalf = track.arenaHalfExtentX + 2f * thickness
        val color = RenderColor(r = 0.28f, g = 0.32f, b = 0.40f)
        return listOf(
            box(
                id = "wall-east",
                position = Vec3(track.arenaHalfExtentX + thickness, halfHeight, 0f),
                scale = Vec3(thickness * 2f, track.wallHeight, longHalf * 2f),
                color = color,
                metallic = 0.1f,
                roughness = 0.8f,
                layer = "track",
            ),
            box(
                id = "wall-west",
                position = Vec3(-track.arenaHalfExtentX - thickness, halfHeight, 0f),
                scale = Vec3(thickness * 2f, track.wallHeight, longHalf * 2f),
                color = color,
                metallic = 0.1f,
                roughness = 0.8f,
                layer = "track",
            ),
            box(
                id = "wall-north",
                position = Vec3(0f, halfHeight, track.arenaHalfExtentZ + thickness),
                scale = Vec3(wideHalf * 2f, track.wallHeight, thickness * 2f),
                color = color,
                metallic = 0.1f,
                roughness = 0.8f,
                layer = "track",
            ),
            box(
                id = "wall-south",
                position = Vec3(0f, halfHeight, -track.arenaHalfExtentZ - thickness),
                scale = Vec3(wideHalf * 2f, track.wallHeight, thickness * 2f),
                color = color,
                metallic = 0.1f,
                roughness = 0.8f,
                layer = "track",
            ),
        )
    }

    private fun obstacles(): List<RenderEntity> = track.obstacles.mapIndexed { index, obstacle ->
        box(
            id = "obstacle-$index",
            position = obstacle.center,
            scale = Vec3(
                obstacle.halfExtents.x * 2f,
                obstacle.halfExtents.y * 2f,
                obstacle.halfExtents.z * 2f,
            ),
            color = RenderColor(r = 0.58f, g = 0.30f, b = 0.10f),
            metallic = 0.1f,
            roughness = 0.7f,
            layer = "track",
        )
    }

    private fun checkpoints(nextIndex: Int): List<RenderEntity> =
        track.orderedCheckpoints.mapIndexed { index, checkpoint ->
            val isNext = index == nextIndex
            val color = when {
                isNext -> RenderColor(r = 0.15f, g = 0.95f, b = 0.55f)
                index < nextIndex -> RenderColor(r = 0.18f, g = 0.55f, b = 0.75f)
                else -> RenderColor(r = 0.22f, g = 0.38f, b = 0.52f)
            }
            box(
                id = "checkpoint-${checkpoint.id}",
                position = Vec3(checkpoint.position.x, 0.05f, checkpoint.position.z),
                scale = Vec3(8f, 0.1f, 8f),
                color = color,
                roughness = if (isNext) 0.35f else 0.8f,
                emissive = if (isNext) RenderColor(r = 0.10f, g = 0.85f, b = 0.40f) else null,
                layer = "checkpoint",
            )
        }

    private fun car(pose: RaceCarPose): RenderEntity = box(
        id = CAR_ID,
        position = pose.position,
        scale = Vec3(1.8f, 0.7f, 3.8f),
        color = RenderColor(r = 0.78f, g = 0.13f, b = 0.10f),
        metallic = 0.6f,
        roughness = 0.28f,
        rotation = RenderVector3(
            x = pose.rotation.pitch,
            y = pose.rotation.yaw,
            z = pose.rotation.roll,
        ),
        layer = "car",
    )

    private fun box(
        id: String,
        position: Vec3,
        scale: Vec3,
        color: RenderColor,
        metallic: Float = 0f,
        roughness: Float = 0.5f,
        rotation: RenderVector3 = RenderVector3(),
        emissive: RenderColor? = null,
        layer: String? = null,
    ): RenderEntity = RenderEntity(
        id = id,
        mesh = RenderMeshKind.BOX,
        position = RenderVector3(
            x = position.x.toDouble(),
            y = position.y.toDouble(),
            z = position.z.toDouble(),
        ),
        rotation = rotation,
        scale = RenderVector3(
            x = scale.x.toDouble(),
            y = scale.y.toDouble(),
            z = scale.z.toDouble(),
        ),
        baseColor = color,
        metallic = metallic,
        roughness = roughness,
        emissive = emissive,
        layer = layer,
    )

    companion object {
        const val SYSTEM_ID: String = "race-demo"
        const val CAR_ID: String = "car"

        val CHASE_CAMERA: RenderCamera = RenderCamera(
            mode = RenderCameraMode.CHASE,
            targetId = CAR_ID,
            distance = 12.0,
            height = 5.0,
        )
    }
}

/** Local +Z forward direction of a chassis quaternion. */
fun Quat.forwardDirection(): Vec3 = rotate(Vec3(0f, 0f, 1f))
