package org.oncraft.audio

/** Public audio facade. Rendering and domain code stay independent of the native backend. */
object AudioEngine {
    @Volatile
    private var backend: AudioBackend = NoopAudioBackend

    @Volatile
    private var volumes = AudioVolumes()

    var masterVolume: Float
        get() = volumes.master
        set(value) = updateVolumes { it.copy(master = value) }

    var musicSpaceVolume: Float
        get() = volumes.musicSpace
        set(value) = updateVolumes { it.copy(musicSpace = value) }

    var musicPlanetVolume: Float
        get() = volumes.musicPlanet
        set(value) = updateVolumes { it.copy(musicPlanet = value) }

    var uiVolume: Float
        get() = volumes.ui
        set(value) = updateVolumes { it.copy(ui = value) }

    var combatVolume: Float
        get() = volumes.combat
        set(value) = updateVolumes { it.copy(combat = value) }

    @Synchronized
    private fun updateVolumes(update: (AudioVolumes) -> AudioVolumes) {
        volumes = update(volumes)
        backend.applyVolumes(volumes)
    }

    @Synchronized
    fun install(next: AudioBackend) {
        val previous = backend
        backend = NoopAudioBackend
        previous.close()
        backend = next
        next.applyVolumes(volumes)
    }

    @Synchronized
    fun close() {
        val previous = backend
        backend = NoopAudioBackend
        previous.close()
    }

    fun play(id: String) = backend.play(id)

    fun playAt(id: String, position: AudioPosition) = backend.playAt(id, position)

    fun setListener(position: AudioPosition, forward: AudioPosition, up: AudioPosition) =
        backend.setListener(position, forward, up)

    fun playMusic(id: String) = backend.playMusic(id)

    fun stopMusic() = backend.stopMusic()

    fun isMusicPlaying(): Boolean = backend.isMusicPlaying()

    fun playLoop(id: String) = backend.playLoop(id)

    fun stopLoop(id: String) = backend.stopLoop(id)

    fun stopAllLoops() = backend.stopAllLoops()

    fun playLoopAt(key: String, soundId: String, position: AudioPosition) =
        backend.playLoopAt(key, soundId, position)

    fun setLoopPosition(key: String, position: AudioPosition) =
        backend.setLoopPosition(key, position)

    fun stopLoopAt(key: String) = backend.stopLoopAt(key)

    fun startStream(id: String, position: AudioPosition? = null): AudioStreamHandle =
        backend.startStream(id, position)

    fun pauseStream(handle: AudioStreamHandle) {
        if (handle != AudioStreamHandle.INVALID) backend.pauseStream(handle)
    }

    fun resumeStream(handle: AudioStreamHandle) {
        if (handle != AudioStreamHandle.INVALID) backend.resumeStream(handle)
    }

    fun stopStream(handle: AudioStreamHandle) {
        if (handle != AudioStreamHandle.INVALID) backend.stopStream(handle)
    }

    fun isStreamPlaying(handle: AudioStreamHandle): Boolean =
        handle != AudioStreamHandle.INVALID && backend.isStreamPlaying(handle)

    fun setStreamVolume(handle: AudioStreamHandle, volume: Float) {
        if (handle != AudioStreamHandle.INVALID) backend.setStreamVolume(handle, volume)
    }

    fun playPlaylist(ids: List<String>, mode: PlaylistMode, repeat: Boolean, seed: Long) {
        if (ids.isEmpty()) return
        backend.playPlaylist(ids.toList(), mode, repeat, seed)
    }

    fun nextTrack() = backend.nextTrack()

    fun previousTrack() = backend.previousTrack()

    fun stopPlaylist() = backend.stopPlaylist()

    fun applyVolumesLive() = backend.applyVolumes(volumes)

    fun clearCache() = backend.clearCache()
}
