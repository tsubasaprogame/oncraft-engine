package org.oncraft.render.lwjgl

import org.joml.Matrix3f
import org.joml.Matrix4f
import org.joml.Vector3f

class MeshTransform(val model: Matrix4f, val normal: Matrix3f) {
    fun mvp(viewProjection: Matrix4f): Matrix4f = Matrix4f(viewProjection).mul(model)

    companion object {
        fun of(translation: Vector3f, yawRadians: Float, scale: Vector3f): MeshTransform {
            val model = Matrix4f()
                .translate(translation)
                .rotateY(yawRadians)
                .scale(scale)
            return MeshTransform(model, model.normal(Matrix3f()))
        }
    }
}
