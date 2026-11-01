package org.oncraft.render.lwjgl

import org.joml.Vector3f
import org.oncraft.render.api.RenderPoint

internal object SceneGeometry {
    const val WORLD_SCALE = 10f
    const val SHIP_HEIGHT = 0.65f

    fun shipWorldPosition(position: RenderPoint) = Vector3f(
        position.x / WORLD_SCALE,
        SHIP_HEIGHT,
        -position.y / WORLD_SCALE,
    )
}
