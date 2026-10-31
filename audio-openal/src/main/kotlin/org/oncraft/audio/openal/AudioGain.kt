package org.oncraft.audio.openal

import org.oncraft.audio.AudioVolumes

object AudioGain {
    fun categoryVolume(id: String, volumes: AudioVolumes): Float = when {
        id.startsWith("audio/ui/") -> volumes.ui
        id.startsWith("audio/combat/") -> volumes.combat
        id.startsWith("audio/music/") -> volumes.musicSpace
        id.startsWith("audio/planets/") -> volumes.musicPlanet
        else -> 1f
    }

    fun effectiveGain(id: String, volumes: AudioVolumes, streamVolume: Float = 1f): Float =
        (volumes.master * categoryVolume(id, volumes) * streamVolume).coerceIn(0f, 1f)
}
