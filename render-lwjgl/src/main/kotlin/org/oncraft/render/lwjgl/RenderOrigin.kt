package org.oncraft.render.lwjgl

import org.joml.Vector3f

data class RenderOrigin(val x: Double = 0.0, val y: Double = 0.0) {
    fun relative(absoluteX: Double, absoluteY: Double, height: Float = 0f): Vector3f = Vector3f(
        ((absoluteX - x) / SceneGeometry.WORLD_SCALE).toFloat(),
        height,
        (-(absoluteY - y) / SceneGeometry.WORLD_SCALE).toFloat(),
    )

    companion object {
        fun at(x: Double, y: Double): RenderOrigin = RenderOrigin(x, y)
    }
}
