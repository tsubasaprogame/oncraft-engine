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
            SpatialAudioCoordinates.position(player.position),
            AudioPosition(cos(heading).toFloat(), 0f, SpatialAudioCoordinates.negate(sin(heading).toFloat())),
            AudioPosition(0f, 1f, 0f),
        )
    }
}
