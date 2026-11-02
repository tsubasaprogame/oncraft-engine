package org.oncraft.render.lwjgl

import org.oncraft.audio.AudioEngine
import org.oncraft.audio.AudioPosition
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderSnapshot

internal class ModuleBreakAudioScene(
    private val playAt: (String, AudioPosition) -> Unit = AudioEngine::playAt,
) {
    private data class ModuleKey(
        val shipId: String,
        val slotIndex: Int,
        val moduleId: String,
    )

    private var current: RenderSnapshot? = null
    private var previous = emptyMap<ModuleKey, Boolean>()

    fun update(snapshot: RenderSnapshot) {
        val old = current
        if (old != null && old.systemId == snapshot.systemId && snapshot.sequence <= old.sequence) return
        if (snapshot.location.kind != RenderLocationKind.SPACE) {
            current = null
            previous = emptyMap()
            return
        }
        if (old?.systemId != snapshot.systemId) previous = emptyMap()

        val next = mutableMapOf<ModuleKey, Boolean>()
        snapshot.ships.forEach { ship ->
            ship.modules.forEach { module ->
                val key = ModuleKey(ship.id, module.slotIndex, module.moduleId)
                if (module.broken && previous[key] == false) {
                    playAt(MODULE_BREAK, SpatialAudioCoordinates.position(ship.position))
                }
                next[key] = module.broken
            }
        }
        previous = next
        current = snapshot
    }

    private companion object {
        const val MODULE_BREAK = "audio/combat/module_break.wav"
    }
}
