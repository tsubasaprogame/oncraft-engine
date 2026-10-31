package org.oncraft.audio.openal

import kotlin.random.Random
import org.oncraft.audio.PlaylistMode

class PlaylistController(
    ids: List<String>,
    mode: PlaylistMode,
    val repeat: Boolean,
    seed: Long,
) {
    private val tracks = ids.toList()
    private val order = when (mode) {
        PlaylistMode.SEQUENTIAL -> tracks.indices.toList()
        PlaylistMode.SHUFFLE -> tracks.indices.toList().shuffled(Random(seed))
    }
    private var position = 0

    val size: Int = tracks.size

    init {
        require(tracks.isNotEmpty()) { "Playlist must not be empty" }
    }

    fun current(): String = tracks[order[position]]

    fun next(): String? {
        if (position + 1 >= size) {
            if (!repeat) return null
            position = 0
        } else {
            position++
        }
        return current()
    }

    fun previous(): String {
        position = when {
            position > 0 -> position - 1
            repeat -> size - 1
            else -> 0
        }
        return current()
    }
}
