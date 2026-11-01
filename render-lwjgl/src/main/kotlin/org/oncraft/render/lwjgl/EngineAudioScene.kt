package org.oncraft.render.lwjgl

import org.oncraft.audio.AudioEngine
import org.oncraft.audio.AudioPosition
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderShip
import org.oncraft.render.api.RenderSnapshot

internal class EngineAudioScene(
    private val playLoopAt: (String, String, AudioPosition) -> Unit = AudioEngine::playLoopAt,
    private val setLoopPosition: (String, AudioPosition) -> Unit = AudioEngine::setLoopPosition,
    private val stopLoopAt: (String) -> Unit = AudioEngine::stopLoopAt,
) {
    private var active = emptyMap<String, String>()

    fun update(snapshot: RenderSnapshot) {
        val player = snapshot.ships.firstOrNull { it.player }
        val selected = if (snapshot.location.kind == RenderLocationKind.SPACE && player != null) {
            val npcs = snapshot.ships.asSequence()
                .filter { !it.player && it.speed > 0.0 }
                .sortedWith(compareBy<RenderShip> { distanceSquared(player, it) }.thenBy { it.id })
                .take(MAX_NPC_LOOPS)
            (listOf(player).filter { it.speed > 0.0 } + npcs).associate { ship ->
                val key = "ship:${snapshot.systemId}:${ship.id}"
                key to ship
            }
        } else {
            emptyMap()
        }

        (active.keys - selected.keys).forEach(stopLoopAt)
        selected.forEach { (key, ship) ->
            val position = SpatialAudioCoordinates.position(ship.position)
            if (active.containsKey(key)) setLoopPosition(key, position)
            else playLoopAt(key, ENGINE_SOUND_ID, position)
        }
        active = selected.mapValues { it.value.id }
    }

    private fun distanceSquared(player: RenderShip, other: RenderShip): Double {
        val dx = (other.position.x - player.position.x).toDouble()
        val dy = (other.position.y - player.position.y).toDouble()
        return dx * dx + dy * dy
    }

    private companion object {
        const val MAX_NPC_LOOPS = 7
        const val ENGINE_SOUND_ID = "audio/combat/engine.wav"
    }
}
