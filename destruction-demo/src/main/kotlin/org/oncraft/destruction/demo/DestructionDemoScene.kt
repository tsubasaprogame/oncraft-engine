package org.oncraft.destruction.demo

import org.oncraft.destruction.PartId
import org.oncraft.destruction.jolt.AssemblyVisualSnapshot
import org.oncraft.destruction.jolt.BreakableAssemblySpec
import org.oncraft.destruction.jolt.JoltDestructionDemo
import org.oncraft.destruction.jolt.PartVisualSnapshot
import org.oncraft.physics.jolt.JoltShape
import org.oncraft.physics.jolt.Quat
import org.oncraft.physics.jolt.Vec3
import org.oncraft.render.api.RENDER_SCHEMA_VERSION
import org.oncraft.render.api.RenderCamera
import org.oncraft.render.api.RenderCameraMode
import org.oncraft.render.api.RenderColor
import org.oncraft.render.api.RenderEntity
import org.oncraft.render.api.RenderMeshKind
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderVector3
import org.oncraft.render.api.RenderWorldPhase
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2

/**
 * Maps a destruction [AssemblyVisualSnapshot] onto the additive entity/camera channel of
 * [RenderSnapshot].
 *
 * Entity order is fixed: one ground/base entity followed by every part sorted by its stable
 * `part-<PartId>` id. No renderer or render-contract field is added; per-part colour, transform
 * and proxy scale use the existing `RenderEntity` fields.
 */
class DestructionDemoScene(
    private val spec: BreakableAssemblySpec = JoltDestructionDemo.spec(),
) {
    fun snapshot(
        sequence: Long,
        tick: Long,
        assembly: AssemblyVisualSnapshot,
    ): RenderSnapshot = RenderSnapshot(
        schemaVersion = RENDER_SCHEMA_VERSION,
        sequence = sequence,
        tick = tick,
        systemId = SYSTEM_ID,
        worldPhase = RenderWorldPhase.RESOLVING,
        ships = emptyList(),
        bodies = emptyList(),
        entities = entitiesFor(assembly),
        camera = CHASE_CAMERA,
    )

    fun entitiesFor(assembly: AssemblyVisualSnapshot): List<RenderEntity> {
        val entities = ArrayList<RenderEntity>(assembly.parts.size + 1)
        entities += base()
        for (part in assembly.parts.sortedBy { it.partId.name }) {
            entities += partEntity(part)
        }
        return entities
    }

    internal fun colorFor(part: PartId): RenderColor =
        PART_COLORS[part.name] ?: FALLBACK_COLOR

    private fun base(): RenderEntity = RenderEntity(
        id = BASE_ID,
        mesh = RenderMeshKind.BOX,
        position = RenderVector3(0.0, -0.1, 0.0),
        scale = RenderVector3(
            (DestructionDemoSimulation.GROUND_HALF_EXTENTS.x * 2f).toDouble(),
            (DestructionDemoSimulation.GROUND_HALF_EXTENTS.y * 2f).toDouble(),
            (DestructionDemoSimulation.GROUND_HALF_EXTENTS.z * 2f).toDouble(),
        ),
        baseColor = RenderColor(r = 0.14f, g = 0.17f, b = 0.18f),
        metallic = 0.05f,
        roughness = 0.95f,
        layer = BASE_LAYER,
    )

    private fun partEntity(part: PartVisualSnapshot): RenderEntity {
        val partSpec = spec.parts[part.partId]
            ?: error("No authored shape for part ${part.partId.name}")
        val baseScale = baseScaleOf(partSpec.shape)
        val scale = Vec3(
            baseScale.x * part.proxyScale.x,
            baseScale.y * part.proxyScale.y,
            baseScale.z * part.proxyScale.z,
        )
        val euler = quatToEulerYXZ(part.rotation)
        return RenderEntity(
            id = entityId(part.partId),
            mesh = RenderMeshKind.BOX,
            position = RenderVector3(
                x = (part.position.x + part.proxyOffset.x).toDouble(),
                y = (part.position.y + part.proxyOffset.y).toDouble(),
                z = (part.position.z + part.proxyOffset.z).toDouble(),
            ),
            rotation = RenderVector3(
                x = euler.pitch,
                y = euler.yaw,
                z = euler.roll,
            ),
            scale = RenderVector3(
                x = scale.x.toDouble(),
                y = scale.y.toDouble(),
                z = scale.z.toDouble(),
            ),
            baseColor = colorFor(part.partId),
            metallic = if (part.partId.name == "glass") 0.15f else 0.35f,
            roughness = if (part.partId.name == "glass") 0.08f else 0.42f,
            layer = PART_LAYER,
        )
    }

    companion object {
        const val SYSTEM_ID: String = "destruction-demo"
        const val BASE_ID: String = "base"
        const val PART_ID_PREFIX: String = "part-"
        const val CHASSIS_PART_ID: String = "chassis"
        const val CHASSIS_ENTITY_ID: String = PART_ID_PREFIX + CHASSIS_PART_ID

        const val BASE_LAYER: String = "base"
        const val PART_LAYER: String = "destruction"

        fun entityId(part: PartId): String = PART_ID_PREFIX + part.name

        val CHASE_CAMERA: RenderCamera = RenderCamera(
            mode = RenderCameraMode.CHASE,
            targetId = CHASSIS_ENTITY_ID,
            distance = 9.0,
            height = 4.5,
        )

        private val FALLBACK_COLOR = RenderColor(r = 0.55f, g = 0.55f, b = 0.60f)

        /** Stable, visually distinct per-part palette. */
        private val PART_COLORS: Map<String, RenderColor> = linkedMapOf(
            "chassis" to RenderColor(r = 0.30f, g = 0.35f, b = 0.42f),
            "engine" to RenderColor(r = 0.86f, g = 0.45f, b = 0.12f),
            "hood" to RenderColor(r = 0.72f, g = 0.16f, b = 0.13f),
            "bumper-front" to RenderColor(r = 0.68f, g = 0.71f, b = 0.75f),
            "bumper-rear" to RenderColor(r = 0.54f, g = 0.57f, b = 0.62f),
            "door-left" to RenderColor(r = 0.16f, g = 0.52f, b = 0.56f),
            "door-right" to RenderColor(r = 0.20f, g = 0.58f, b = 0.62f),
            "wheel-front-left" to RenderColor(r = 0.11f, g = 0.11f, b = 0.13f),
            "wheel-front-right" to RenderColor(r = 0.15f, g = 0.15f, b = 0.18f),
            "glass" to RenderColor(r = 0.34f, g = 0.72f, b = 0.86f),
        )

        private fun baseScaleOf(shape: JoltShape): Vec3 = when (shape) {
            is JoltShape.Box -> Vec3(
                shape.halfExtents.x * 2f,
                shape.halfExtents.y * 2f,
                shape.halfExtents.z * 2f,
            )
            is JoltShape.Sphere -> Vec3(
                shape.radius * 2f,
                shape.radius * 2f,
                shape.radius * 2f,
            )
            is JoltShape.Capsule -> Vec3(
                shape.radius * 2f,
                (shape.halfHeight + shape.radius) * 2f,
                shape.radius * 2f,
            )
            else -> Vec3(1f, 1f, 1f)
        }
    }
}

/** Euler angles in the render contract's YXZ order: yaw, pitch, roll. */
internal data class DemoEulerYXZ(
    val yaw: Double,
    val pitch: Double,
    val roll: Double,
)

/** Converts a Jolt quaternion to the render contract's Euler angles. */
internal fun quatToEulerYXZ(rotation: Quat): DemoEulerYXZ {
    val x = rotation.x.toDouble()
    val y = rotation.y.toDouble()
    val z = rotation.z.toDouble()
    val w = rotation.w.toDouble()

    val m00 = 1.0 - 2.0 * (y * y + z * z)
    val m02 = 2.0 * (x * z + w * y)
    val m10 = 2.0 * (x * y + w * z)
    val m11 = 1.0 - 2.0 * (x * x + z * z)
    val m12 = 2.0 * (y * z - w * x)
    val m20 = 2.0 * (x * z - w * y)
    val m22 = 1.0 - 2.0 * (x * x + y * y)

    val sinPitch = (-m12).coerceIn(-1.0, 1.0)
    val pitch = asin(sinPitch)
    if (abs(sinPitch) < 0.999_999_9) {
        return DemoEulerYXZ(
            yaw = atan2(m02, m22),
            pitch = pitch,
            roll = atan2(m10, m11),
        )
    }
    return DemoEulerYXZ(
        yaw = atan2(-m20, m00),
        pitch = pitch,
        roll = 0.0,
    )
}
