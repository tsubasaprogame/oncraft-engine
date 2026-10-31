package org.oncraft.audio

interface AudioBackend : AutoCloseable {
    fun play(id: String)
    fun playAt(id: String, position: AudioPosition)
    fun setListener(position: AudioPosition, forward: AudioPosition, up: AudioPosition)
    fun playMusic(id: String)
    fun stopMusic()
    fun isMusicPlaying(): Boolean
    fun playLoop(id: String)
    fun stopLoop(id: String)
    fun stopAllLoops()
    fun playLoopAt(key: String, soundId: String, position: AudioPosition)
    fun setLoopPosition(key: String, position: AudioPosition)
    fun stopLoopAt(key: String)
    fun startStream(id: String, position: AudioPosition?): AudioStreamHandle
    fun pauseStream(handle: AudioStreamHandle)
    fun resumeStream(handle: AudioStreamHandle)
    fun stopStream(handle: AudioStreamHandle)
    fun isStreamPlaying(handle: AudioStreamHandle): Boolean
    fun setStreamVolume(handle: AudioStreamHandle, volume: Float)
    fun playPlaylist(ids: List<String>, mode: PlaylistMode, repeat: Boolean, seed: Long)
    fun nextTrack()
    fun previousTrack()
    fun stopPlaylist()
    fun applyVolumes(volumes: AudioVolumes)
    fun clearCache()
    override fun close()
}

object NoopAudioBackend : AudioBackend {
    override fun play(id: String) = Unit
    override fun playAt(id: String, position: AudioPosition) = Unit
    override fun setListener(position: AudioPosition, forward: AudioPosition, up: AudioPosition) = Unit
    override fun playMusic(id: String) = Unit
    override fun stopMusic() = Unit
    override fun isMusicPlaying(): Boolean = false
    override fun playLoop(id: String) = Unit
    override fun stopLoop(id: String) = Unit
    override fun stopAllLoops() = Unit
    override fun playLoopAt(key: String, soundId: String, position: AudioPosition) = Unit
    override fun setLoopPosition(key: String, position: AudioPosition) = Unit
    override fun stopLoopAt(key: String) = Unit
    override fun startStream(id: String, position: AudioPosition?): AudioStreamHandle = AudioStreamHandle.INVALID
    override fun pauseStream(handle: AudioStreamHandle) = Unit
    override fun resumeStream(handle: AudioStreamHandle) = Unit
    override fun stopStream(handle: AudioStreamHandle) = Unit
    override fun isStreamPlaying(handle: AudioStreamHandle): Boolean = false
    override fun setStreamVolume(handle: AudioStreamHandle, volume: Float) = Unit
    override fun playPlaylist(ids: List<String>, mode: PlaylistMode, repeat: Boolean, seed: Long) = Unit
    override fun nextTrack() = Unit
    override fun previousTrack() = Unit
    override fun stopPlaylist() = Unit
    override fun applyVolumes(volumes: AudioVolumes) = Unit
    override fun clearCache() = Unit
    override fun close() = Unit
}
