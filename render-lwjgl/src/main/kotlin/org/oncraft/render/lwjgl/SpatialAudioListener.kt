package org.oncraft.render.lwjgl

import org.oncraft.audio.AudioEngine
import org.oncraft.audio.AudioPosition
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderSnapshot
import kotlin.math.cos
import kotlin.math.sin

/** Render-thread-only mapping of authoritative snapshots to the OpenAL listener. */
internal class SpatialAudioListener(
    private val setListener: (AudioPosition, AudioPosition, AudioPosition) -> Unit = AudioEngine::setListener,
) {
    fun update(snapshot: RenderSnapshot) {
        if (snapshot.location.kind != RenderLocationKind.SPACE) return
        val player = snapshot.ships.firstOrNull { it.player } ?: return
        val heading = player.heading
        setListener(
            AudioPosition(
                player.position.x / SceneGeometry.WORLD_SCALE,
                0f,
                negate(player.position.y) / SceneGeometry.WORLD_SCALE,
            ),
            AudioPosition(cos(heading).toFloat(), 0f, negate(sin(heading).toFloat())),
            AudioPosition(0f, 1f, 0f),
        )
    }

    private fun negate(value: Float): Float = if (value == 0f) 0f else -value
}
