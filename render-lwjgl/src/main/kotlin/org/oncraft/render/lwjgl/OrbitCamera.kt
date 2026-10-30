package org.oncraft.render.lwjgl

import org.joml.Math
import org.joml.Matrix4d
import org.joml.Matrix4f
import org.joml.Vector3d
import org.joml.Vector3f
import kotlin.math.abs

class OrbitCamera {
    var yaw = 0.6f
        private set
    var distance = 70f
        private set

    fun rotate(delta: Float) {
        yaw += delta
    }

    fun zoom(delta: Float) {
        distance = (distance + delta).coerceIn(10f, 250f)
    }

    fun position(target: Vector3f) = Vector3f(
        target.x + Math.sin(yaw) * distance,
        target.y + distance * 0.7f,
        target.z + Math.cos(yaw) * distance,
    )

    fun view(target: Vector3f): Matrix4f = Matrix4f().lookAt(
        position(target), target, Vector3f(0f, 1f, 0f),
    )

    fun projection(aspect: Float): Matrix4f =
        Matrix4f().perspective(Math.toRadians(60f), aspect, 0.1f, 2000f)

    fun screenToGround(
        windowX: Double,
        windowY: Double,
        width: Int,
        height: Int,
        target: Vector3f,
    ): Vector3f? {
        val nx = 2.0 * windowX / width - 1.0
        val ny = 1.0 - 2.0 * windowY / height
        val inverse = Matrix4d(projection(width.toFloat() / height))
            .mul(Matrix4d(view(target)))
            .invert()
        val near = inverse.transformProject(Vector3d(nx, ny, -1.0))
        val far = inverse.transformProject(Vector3d(nx, ny, 1.0))
        val direction = far.sub(near).normalize()
        if (abs(direction.y) < 0.00001) return null
        val distanceToGround = -near.y / direction.y
        if (distanceToGround < 0.0) return null
        return Vector3f(near.add(direction.mul(distanceToGround)))
    }
}
