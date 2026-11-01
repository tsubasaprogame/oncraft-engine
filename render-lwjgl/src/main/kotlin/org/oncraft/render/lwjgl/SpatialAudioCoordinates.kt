package org.oncraft.render.lwjgl

import org.oncraft.audio.AudioPosition
import org.oncraft.render.api.RenderPoint

internal object SpatialAudioCoordinates {
    fun position(point: RenderPoint) = AudioPosition(
        point.x / SceneGeometry.WORLD_SCALE,
        0f,
        negate(point.y) / SceneGeometry.WORLD_SCALE,
    )

    fun negate(value: Float): Float = if (value == 0f) 0f else -value
}
