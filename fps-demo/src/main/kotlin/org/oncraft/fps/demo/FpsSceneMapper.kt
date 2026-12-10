package org.oncraft.fps.demo

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.sqrt
import org.oncraft.fps.FpsArenaPart
import org.oncraft.fps.FpsPartKind
import org.oncraft.fps.FpsPartShape
import org.oncraft.fps.FpsShot
import org.oncraft.fps.FpsSnapshot
import org.oncraft.fps.FpsTarget
import org.oncraft.render.api.RenderCamera
import org.oncraft.render.api.RenderCameraMode
import org.oncraft.render.api.RenderColor
import org.oncraft.render.api.RenderEntity
import org.oncraft.render.api.RenderMeshKind
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderVector3
import org.oncraft.render.api.RenderWorldPhase

/**
 * Maps the deterministic FPS world to the versioned render contract.
 *
 * The camera carries an explicit world-space eye plus yaw/pitch, so no player
 * entity is needed. Tracers are short-lived thin boxes, which keeps the demo
 * within the existing `entities` channel.
 */
object FpsSceneMapper {
    fun map(snapshot: FpsSnapshot, sequence: Long): RenderSnapshot {
        val entities = ArrayList<RenderEntity>()
        snapshot.arena.mapTo(entities) { it.toRenderEntity() }
        snapshot.targets.mapTo(entities) { it.toRenderEntity() }
        snapshot.shots.forEachIndexed { index, shot ->
            entities += shot.toTracerEntity(index)
        }
        entities.sortBy { it.id }

        val camera = RenderCamera(
            mode = RenderCameraMode.FIRST_PERSON,
            eyePosition = RenderVector3(
                x = snapshot.camera.eyePosition.x.toDouble(),
                y = snapshot.camera.eyePosition.y.toDouble(),
                z = snapshot.camera.eyePosition.z.toDouble(),
            ),
            yaw = snapshot.camera.yaw,
            pitch = snapshot.camera.pitch,
            fov = snapshot.camera.fovRadians,
        )

        return RenderSnapshot(
            sequence = sequence,
            tick = snapshot.tick,
            systemId = "fps-demo",
            worldPhase = RenderWorldPhase.RESOLVING,
            ships = emptyList(),
            bodies = emptyList(),
            entities = entities,
            camera = camera,
        )
    }

    private fun FpsArenaPart.toRenderEntity(): RenderEntity {
        val scale = when (shape) {
            FpsPartShape.BOX -> RenderVector3(
                (halfExtents.x * 2f).toDouble(),
                (halfExtents.y * 2f).toDouble(),
                (halfExtents.z * 2f).toDouble(),
            )

            FpsPartShape.CAPSULE -> RenderVector3(
                (radius * 2f).toDouble(),
                ((halfHeight + radius) * 2f).toDouble(),
                (radius * 2f).toDouble(),
            )

            FpsPartShape.SPHERE -> RenderVector3(
                (radius * 2f).toDouble(),
                (radius * 2f).toDouble(),
                (radius * 2f).toDouble(),
            )
        }
        val color = when (kind) {
            FpsPartKind.FLOOR -> RenderColor(0.36f, 0.37f, 0.39f)
            FpsPartKind.WALL -> RenderColor(0.22f, 0.24f, 0.28f)
            FpsPartKind.CRATE -> RenderColor(0.46f, 0.33f, 0.19f)
            FpsPartKind.OBSTACLE -> RenderColor(0.3f, 0.3f, 0.32f)
        }
        return RenderEntity(
            id = id,
            mesh = when (shape) {
                FpsPartShape.BOX -> RenderMeshKind.BOX
                FpsPartShape.CAPSULE -> RenderMeshKind.CAPSULE
                FpsPartShape.SPHERE -> RenderMeshKind.SPHERE
            },
            position = RenderVector3(
                position.x.toDouble(),
                position.y.toDouble(),
                position.z.toDouble(),
            ),
            scale = scale,
            baseColor = color,
            roughness = if (kind == FpsPartKind.FLOOR) 0.9f else 0.7f,
            layer = kind.name.lowercase(),
        )
    }

    private fun FpsTarget.toRenderEntity(): RenderEntity {
        val ratio = if (maxHealth <= 0) 0f else health.toFloat() / maxHealth
        val color = if (alive) {
            RenderColor(
                r = (1f - ratio).coerceIn(0f, 1f),
                g = ratio.coerceIn(0f, 1f),
                b = 0.18f,
            )
        } else {
            RenderColor(0.18f, 0.18f, 0.2f)
        }
        return RenderEntity(
            id = id,
            mesh = RenderMeshKind.CAPSULE,
            position = RenderVector3(
                position.x.toDouble(),
                position.y.toDouble(),
                position.z.toDouble(),
            ),
            scale = RenderVector3(
                (radius * 2f).toDouble(),
                ((halfHeight + radius) * 2f).toDouble(),
                (radius * 2f).toDouble(),
            ),
            baseColor = color,
            roughness = 0.55f,
            emissive = if (alive) RenderColor(0f, 0.08f * ratio, 0f) else null,
            layer = "target",
        )
    }

    private fun FpsShot.toTracerEntity(index: Int): RenderEntity {
        val dx = (to.x - from.x).toDouble()
        val dy = (to.y - from.y).toDouble()
        val dz = (to.z - from.z).toDouble()
        val length = sqrt(dx * dx + dy * dy + dz * dz)
        val safeLength = length.coerceAtLeast(1e-4)
        val yaw = atan2(dx, dz).toFloat()
        val pitch = asin((dy / safeLength).coerceIn(-1.0, 1.0)).toFloat()
        return RenderEntity(
            id = "tracer-${tick}-$index",
            mesh = RenderMeshKind.BOX,
            position = RenderVector3(
                ((from.x + to.x) * 0.5f).toDouble(),
                ((from.y + to.y) * 0.5f).toDouble(),
                ((from.z + to.z) * 0.5f).toDouble(),
            ),
            rotation = RenderVector3(0.0, yaw.toDouble(), pitch.toDouble()),
            scale = RenderVector3(0.02, 0.02, safeLength),
            baseColor = RenderColor(1f, 0.9f, 0.35f),
            roughness = 0.4f,
            emissive = RenderColor(1f, 0.75f, 0.2f),
            layer = "tracer",
        )
    }

    private inline fun <T> List<T>.mapTo(
        destination: MutableList<RenderEntity>,
        transform: (T) -> RenderEntity,
    ) {
        for (item in this) {
            destination += transform(item)
        }
    }
}
