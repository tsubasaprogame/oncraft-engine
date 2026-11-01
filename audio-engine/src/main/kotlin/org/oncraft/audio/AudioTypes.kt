package org.oncraft.audio

data class AudioPosition(val x: Float, val y: Float, val z: Float) {
    companion object {
        val ZERO = AudioPosition(0f, 0f, 0f)
    }
}

@ConsistentCopyVisibility
data class AudioStreamHandle internal constructor(val id: Long) {
    companion object {
        val INVALID = AudioStreamHandle(0L)

        /** Creates a backend-owned handle without exposing an OpenAL source ID. */
        fun of(id: Long): AudioStreamHandle {
            require(id > 0) { "Stream handle ID must be positive" }
            return AudioStreamHandle(id)
        }
    }
}

enum class PlaylistMode {
    SEQUENTIAL,
    SHUFFLE,
}

data class AudioVolumes(
    val master: Float = 0.7f,
    val musicSpace: Float = 0.6f,
    val musicPlanet: Float = 0.6f,
    val ui: Float = 0.8f,
    val combat: Float = 0.8f,
)
