package org.oncraft.race.demo

import kotlin.math.cos
import kotlin.math.sin
import org.oncraft.animation.AnimationClip
import org.oncraft.animation.AnimationPlayer
import org.oncraft.animation.Bone
import org.oncraft.animation.BoneChannel
import org.oncraft.animation.Quat as AnimQuat
import org.oncraft.animation.QuatKey
import org.oncraft.animation.Skeleton
import org.oncraft.animation.Transform
import org.oncraft.animation.Vec3 as AnimVec3
import org.oncraft.physics.jolt.JoltVehicleConfig
import org.oncraft.physics.jolt.Quat
import org.oncraft.physics.jolt.RaceSnapshot
import org.oncraft.physics.jolt.RaceTrack
import org.oncraft.physics.jolt.Vec3
import org.oncraft.render.api.RenderCamera
import org.oncraft.render.api.RenderCameraMode
import org.oncraft.render.api.RenderColor
import org.oncraft.render.api.RenderEntity
import org.oncraft.render.api.RenderMeshKind
import org.oncraft.render.api.RenderModelInstance
import org.oncraft.render.api.RenderRaceHud
import org.oncraft.render.api.RenderSkinnedEntity
import org.oncraft.render.api.RenderSkinnedMeshKind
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

/** Stable id and pose of one ghost-car AI opponent. */
data class RaceOpponentPose(
    val id: String,
    val pose: RaceCarPose,
)

/**
 * Maps a [RaceSnapshot] onto the additive entity/camera channel of [RenderSnapshot].
 *
 * The entity list is built in a fixed order (ground, walls, obstacles, checkpoints, car) and
 * never uses randomness. The native client also sorts entities by id, so the published order is
 * deterministic twice over.
 */
class RaceScene(
    private val track: RaceTrack,
    private val skinnedEnabled: Boolean = skinnedEnabledFromProperty(),
    private val vehicleConfig: JoltVehicleConfig = JoltVehicleConfig(),
    private val modelConfig: RaceModelConfig = RaceModelConfig.EMPTY,
) {

    private val barSkeleton: Skeleton = Skeleton(
        listOf(
            Bone("base", parentIndex = -1, bindPose = Transform()),
            Bone(
                "tip",
                parentIndex = 0,
                bindPose = Transform(translation = AnimVec3(0f, 1f, 0f)),
            ),
        ),
    )
    private val barClip: AnimationClip = AnimationClip(
        name = "bar-sway",
        durationSeconds = 2f,
        channels = listOf(
            BoneChannel(
                boneIndex = 1,
                rotation = listOf(
                    QuatKey(0f, AnimQuat.IDENTITY),
                    QuatKey(1f, AnimQuat.fromAxisAngle(AnimVec3.UNIT_X, 0.55f)),
                    QuatKey(2f, AnimQuat.IDENTITY),
                ),
            ),
        ),
    )
    private val barPlayer: AnimationPlayer = AnimationPlayer(barSkeleton, barClip)
    private val barInverseBind: List<DoubleArray> = barSkeleton.bindWorldPoses.map { pose ->
        transformToColumnMajor(inverseOf(pose))
    }

    fun carPose(race: RaceSnapshot): RaceCarPose {
        val transform = race.carTransform
        return RaceCarPose(
            position = transform.position,
            rotation = quatToEulerYXZ(transform.rotation),
            forward = transform.rotation.forwardDirection(),
            speed = race.speed,
        )
    }

    fun snapshot(
        sequence: Long,
        tick: Long,
        race: RaceSnapshot,
        opponents: List<RaceOpponentPose> = emptyList(),
        appliedSteer: Float = 0f,
        wheelSpinRadians: List<Double> = emptyList(),
        raceHud: RenderRaceHud? = null,
    ): RenderSnapshot {
        val pose = carPose(race)
        val truckModelInstances = RaceTruckModelGeometry.modelInstances(
            vehicleConfig = vehicleConfig,
            modelConfig = modelConfig,
            pose = pose,
            appliedSteer = appliedSteer,
            wheelSpinRadians = wheelSpinRadians,
        )
        val modelInstances: List<RenderModelInstance> = buildList {
            modelConfig.world.toModelInstance()?.let(::add)
            addAll(truckModelInstances)
        }
        val worldConfigured = modelConfig.world.isConfigured
        return RenderSnapshot(
            schemaVersion = RENDER_SCHEMA_VERSION,
            sequence = sequence,
            tick = tick,
            systemId = SYSTEM_ID,
            worldPhase = RenderWorldPhase.RESOLVING,
            ships = emptyList(),
            bodies = emptyList(),
            entities = buildEntities(
                race.nextCheckpointIndex,
                pose,
                opponents,
                hidePlayerBox = truckModelInstances.isNotEmpty(),
                includePlaceholders = !worldConfigured && track.terrain == null,
            ),
            camera = chaseCamera(pose),
            skinnedEntities = buildSkinnedEntities(race.tick),
            modelInstances = modelInstances,
            raceHud = raceHud,
        )
    }

    /**
     * Chase camera with deterministic terrain clearance: flat tracks keep [CHASE_CAMERA]
     * byte-compatible, while height-field tracks raise [RenderCamera.height] just enough
     * that the sightline from the eye behind the car to the chassis stays above the
     * interpolated terrain (hills behind the car would otherwise swallow the camera).
     */
    private fun chaseCamera(pose: RaceCarPose): RenderCamera {
        val terrain = track.terrain ?: return CHASE_CAMERA
        val baseHeight = CHASE_CAMERA.height ?: return CHASE_CAMERA
        val distance = CHASE_CAMERA.distance ?: return CHASE_CAMERA
        val yaw = pose.rotation.yaw
        // Native chase yaw is entity yaw + PI, so the eye sits behind the car's forward axis.
        val directionX = -sin(yaw).toFloat()
        val directionZ = -cos(yaw).toFloat()
        val car = pose.position
        var required = baseHeight
        for (step in 1..CAMERA_CLEARANCE_SAMPLES) {
            val fraction = step.toFloat() / CAMERA_CLEARANCE_SAMPLES.toFloat()
            val ground = terrain.worldHeightAt(
                car.x + directionX * distance.toFloat() * fraction,
                car.z + directionZ * distance.toFloat() * fraction,
            ) ?: continue
            // Sightline height at this fraction is car.y + fraction * height. The eye
            // itself needs wider clearance; intermediate points only need to stay above
            // the surface so hills between the car and the eye do not occlude the car.
            val margin = if (step == CAMERA_CLEARANCE_SAMPLES) {
                CAMERA_TERRAIN_CLEARANCE
            } else {
                CAMERA_SIGHTLINE_MARGIN
            }
            val needed = (ground.toDouble() + margin - car.y.toDouble()) /
                fraction.toDouble()
            if (needed > required) {
                required = needed
            }
        }
        if (required <= baseHeight) {
            return CHASE_CAMERA
        }
        return CHASE_CAMERA.copy(height = required.coerceAtMost(CAMERA_MAX_TERRAIN_HEIGHT))
    }

    private fun buildEntities(
        nextCheckpointIndex: Int,
        pose: RaceCarPose,
        opponents: List<RaceOpponentPose>,
        hidePlayerBox: Boolean = false,
        includePlaceholders: Boolean = true,
    ): List<RenderEntity> {
        val entities = ArrayList<RenderEntity>()
        if (includePlaceholders) {
            entities += ground()
            entities += walls()
            entities += obstacles()
        }
        entities += checkpoints(nextCheckpointIndex)
        entities += car(pose, hidePlayerBox)
        opponents.forEachIndexed { index, opponent ->
            entities += opponentCar(opponent, index)
        }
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

    private fun checkpoints(nextIndex: Int): List<RenderEntity> {
        val terrainTrack = track.terrain != null
        return track.orderedCheckpoints.mapIndexed { index, checkpoint ->
            val isNext = index == nextIndex
            val color = when {
                isNext -> RenderColor(r = 0.15f, g = 0.95f, b = 0.55f)
                index < nextIndex -> RenderColor(r = 0.18f, g = 0.55f, b = 0.75f)
                else -> RenderColor(r = 0.22f, g = 0.38f, b = 0.52f)
            }
            val position = if (terrainTrack) {
                checkpoint.position
            } else {
                Vec3(checkpoint.position.x, 0.05f, checkpoint.position.z)
            }
            val scale = if (terrainTrack) {
                // A slim vertical beacon marks the trigger volume without walling off the road.
                Vec3(0.8f, 6f, 0.8f)
            } else {
                Vec3(8f, 0.1f, 8f)
            }
            box(
                id = "checkpoint-${checkpoint.id}",
                position = position,
                scale = scale,
                color = color,
                roughness = if (isNext) 0.35f else 0.8f,
                emissive = if (isNext) RenderColor(r = 0.10f, g = 0.85f, b = 0.40f) else null,
                layer = "checkpoint",
            )
        }
    }

    private fun car(pose: RaceCarPose, hidden: Boolean = false): RenderEntity = box(
        id = CAR_ID,
        position = pose.position,
        // With imported truck visuals the box stays as the CHASE camera anchor:
        // position/rotation still drive `camera.targetId="car"`, while zero scale
        // collapses the placeholder to degenerate geometry so it draws no pixels.
        scale = if (hidden) Vec3(0f, 0f, 0f) else Vec3(1.8f, 0.7f, 3.8f),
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

    private fun opponentCar(opponent: RaceOpponentPose, index: Int): RenderEntity = box(
        id = opponent.id,
        position = opponent.pose.position,
        scale = Vec3(1.8f, 0.7f, 3.8f),
        color = OPPONENT_COLORS[index % OPPONENT_COLORS.size],
        metallic = 0.5f,
        roughness = 0.32f,
        rotation = RenderVector3(
            x = opponent.pose.rotation.pitch,
            y = opponent.pose.rotation.yaw,
            z = opponent.pose.rotation.roll,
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

    private fun buildSkinnedEntities(tick: Long): List<RenderSkinnedEntity> {
        if (!skinnedEnabled) {
            return emptyList()
        }
        barPlayer.seek(tick / PHYSICS_HZ)
        val world = barPlayer.evaluate().world
        val palette = ArrayList<Double>(world.size * 16)
        for (index in world.indices) {
            palette.addAll(multiply(transformToColumnMajor(world[index]), barInverseBind[index]).toList())
        }
        val start = track.startPose.position
        val barX = start.x + 3f
        val barZ = start.z + 2.5f
        val barY = (track.terrain?.worldHeightAt(barX, barZ) ?: 0f) + 0.02f
        return listOf(
            RenderSkinnedEntity(
                id = SKINNED_ID,
                mesh = RenderSkinnedMeshKind.BAR,
                position = RenderVector3(
                    x = barX.toDouble(),
                    y = barY.toDouble(),
                    z = barZ.toDouble(),
                ),
                rotation = RenderVector3(x = 0.0, y = 0.35, z = 0.0),
                scale = RenderVector3(x = 0.7, y = 1.8, z = 0.7),
                baseColor = RenderColor(r = 0.20f, g = 0.90f, b = 0.40f),
                metallic = 0.15f,
                roughness = 0.4f,
                palette = palette,
            ),
        )
    }

    private fun inverseOf(transform: Transform): Transform {
        val rotation = transform.rotation.normalized()
        val inverseRotation = AnimQuat(-rotation.x, -rotation.y, -rotation.z, rotation.w)
        val rotated = inverseRotation.rotate(
            AnimVec3(
                -transform.translation.x,
                -transform.translation.y,
                -transform.translation.z,
            ),
        )
        return Transform(
            translation = AnimVec3(
                rotated.x / transform.scale.x,
                rotated.y / transform.scale.y,
                rotated.z / transform.scale.z,
            ),
            rotation = inverseRotation,
            scale = AnimVec3(
                1f / transform.scale.x,
                1f / transform.scale.y,
                1f / transform.scale.z,
            ),
        )
    }

    private fun transformToColumnMajor(transform: Transform): DoubleArray {
        val q = transform.rotation.normalized()
        val x = q.x.toDouble()
        val y = q.y.toDouble()
        val z = q.z.toDouble()
        val w = q.w.toDouble()
        val xx = x * x
        val yy = y * y
        val zz = z * z
        val xy = x * y
        val xz = x * z
        val yz = y * z
        val wx = w * x
        val wy = w * y
        val wz = w * z
        val sx = transform.scale.x.toDouble()
        val sy = transform.scale.y.toDouble()
        val sz = transform.scale.z.toDouble()
        return doubleArrayOf(
            (1.0 - 2.0 * (yy + zz)) * sx, 2.0 * (xy + wz) * sx, 2.0 * (xz - wy) * sx, 0.0,
            2.0 * (xy - wz) * sy, (1.0 - 2.0 * (xx + zz)) * sy, 2.0 * (yz + wx) * sy, 0.0,
            2.0 * (xz + wy) * sz, 2.0 * (yz - wx) * sz, (1.0 - 2.0 * (xx + yy)) * sz, 0.0,
            transform.translation.x.toDouble(),
            transform.translation.y.toDouble(),
            transform.translation.z.toDouble(),
            1.0,
        )
    }

    private fun multiply(left: DoubleArray, right: DoubleArray): DoubleArray {
        require(left.size == 16 && right.size == 16) { "4x4 matrices must contain 16 values" }
        val result = DoubleArray(16)
        for (column in 0 until 4) {
            for (row in 0 until 4) {
                var value = 0.0
                for (k in 0 until 4) {
                    value += left[k * 4 + row] * right[column * 4 + k]
                }
                result[column * 4 + row] = value
            }
        }
        return result
    }

    companion object {
        const val SYSTEM_ID: String = "race-demo"
        const val CAR_ID: String = "car"
        const val SKINNED_ID: String = "skinned-bar"
        const val PHYSICS_HZ: Float = 60f
        const val CAMERA_CLEARANCE_SAMPLES: Int = 10
        const val CAMERA_TERRAIN_CLEARANCE: Double = 1.5
        const val CAMERA_SIGHTLINE_MARGIN: Double = 0.35
        const val CAMERA_MAX_TERRAIN_HEIGHT: Double = 80.0

        fun skinnedEnabledFromProperty(): Boolean =
            System.getProperty("oncraft.race.skinned")?.trim()?.equals("true", ignoreCase = true) == true

        val CHASE_CAMERA: RenderCamera = RenderCamera(
            mode = RenderCameraMode.CHASE,
            targetId = CAR_ID,
            distance = 12.0,
            height = 5.0,
        )

        /** Stable colours for the opt-in ghost cars; index matches the bot number. */
        private val OPPONENT_COLORS = listOf(
            RenderColor(r = 0.15f, g = 0.45f, b = 0.95f),
            RenderColor(r = 0.95f, g = 0.70f, b = 0.10f),
            RenderColor(r = 0.20f, g = 0.80f, b = 0.35f),
        )
    }
}

/** Local +Z forward direction of a chassis quaternion. */
fun Quat.forwardDirection(): Vec3 = rotate(Vec3(0f, 0f, 1f))
