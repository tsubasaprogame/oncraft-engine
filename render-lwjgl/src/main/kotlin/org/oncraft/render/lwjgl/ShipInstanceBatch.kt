package org.oncraft.render.lwjgl

import org.joml.Matrix3f
import org.joml.Matrix4f
import org.joml.Vector3f
import org.oncraft.render.api.RenderShip

class MeshInstance(val model: Matrix4f, val normal: Matrix3f, val color: Vector3f)

object ShipInstanceBatch {
    fun build(ships: List<RenderShip>): List<MeshInstance> = ships.map { ship ->
        val transform = MeshTransform.of(
            translation = SceneGeometry.shipWorldPosition(ship.position),
            yawRadians = org.joml.Math.toRadians(ship.heading).toFloat(),
            scale = Vector3f(1.2f, 0.5f, 2f),
        )
        val color = if (ship.player) Vector3f(0.15f, 0.85f, 1f) else Vector3f(1f, 0.48f, 0.12f)
        MeshInstance(transform.model, transform.normal, color)
    }
}

object InstancePacker {
    const val FLOATS_PER_INSTANCE = 28

    fun pack(instances: List<MeshInstance>): FloatArray =
        packInto(instances, FloatArray(instances.size * FLOATS_PER_INSTANCE))

    fun packInto(instances: List<MeshInstance>, output: FloatArray): FloatArray {
        require(output.size >= instances.size * FLOATS_PER_INSTANCE) { "Insufficient instance packing storage" }
        instances.forEachIndexed { index, instance ->
            val offset = index * FLOATS_PER_INSTANCE
            instance.model.get(output, offset)
            instance.normal.get(output, offset + 16)
            output[offset + 25] = instance.color.x
            output[offset + 26] = instance.color.y
            output[offset + 27] = instance.color.z
        }
        return output
    }
}
