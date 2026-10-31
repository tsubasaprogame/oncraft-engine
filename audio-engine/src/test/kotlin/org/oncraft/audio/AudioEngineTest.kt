package org.oncraft.audio

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class AudioEngineTest {
    @Test
    fun `existing api delegates and install preserves volumes`() {
        val fake = FakeAudioBackend()
        AudioEngine.masterVolume = 0.4f
        AudioEngine.uiVolume = 0.5f

        AudioEngine.install(fake)
        AudioEngine.play("audio/ui/click.wav")
        AudioEngine.playAt("audio/combat/laser.wav", AudioPosition(1f, 2f, 3f))

        assertEquals("audio/ui/click.wav", fake.played.single())
        assertEquals(AudioPosition(1f, 2f, 3f), fake.lastPosition)
        assertEquals(0.4f, fake.volumes.master)
        assertEquals(0.5f, fake.volumes.ui)
    }

    @Test
    fun `invalid handles and empty playlist are safe`() {
        val fake = FakeAudioBackend()
        AudioEngine.install(fake)

        AudioEngine.playPlaylist(emptyList(), PlaylistMode.SEQUENTIAL, false, 1L)
        AudioEngine.stopStream(AudioStreamHandle.INVALID)

        assertEquals(0, fake.playlistCalls)
        assertFalse(AudioEngine.isStreamPlaying(AudioStreamHandle.INVALID))
    }

    @Test
    fun `install closes previous backend`() {
        val first = FakeAudioBackend()
        val second = FakeAudioBackend()
        AudioEngine.install(first)

        AudioEngine.install(second)

        assertEquals(1, first.closeCalls)
        assertEquals(0, second.closeCalls)
    }

    @Test
    fun `application lifecycle closes backend after normal return`() {
        val fake = FakeAudioBackend()

        val result = AudioLifecycle.run(
            install = { AudioEngine.install(fake) },
            block = { 42 },
        )

        assertEquals(42, result)
        assertEquals(1, fake.closeCalls)
    }

    @Test
    fun `application lifecycle closes backend when application fails`() {
        val fake = FakeAudioBackend()

        val failure = kotlin.test.assertFailsWith<IllegalStateException> {
            AudioLifecycle.run(
                install = { AudioEngine.install(fake) },
                block = { error("application failed") },
            )
        }

        assertEquals("application failed", failure.message)
        assertEquals(1, fake.closeCalls)
    }

    @AfterTest
    fun cleanup() = AudioEngine.close()
}

private class FakeAudioBackend : AudioBackend {
    val played = mutableListOf<String>()
    var lastPosition: AudioPosition? = null
    var volumes = AudioVolumes()
    var playlistCalls = 0
    var closeCalls = 0

    override fun play(id: String) { played += id }
    override fun playAt(id: String, position: AudioPosition) { lastPosition = position }
    override fun setListener(position: AudioPosition, forward: AudioPosition, up: AudioPosition) = Unit
    override fun playMusic(id: String) = Unit
    override fun stopMusic() = Unit
    override fun isMusicPlaying(): Boolean = false
    override fun playLoop(id: String) = Unit
    override fun stopLoop(id: String) = Unit
    override fun stopAllLoops() = Unit
    override fun startStream(id: String, position: AudioPosition?): AudioStreamHandle = AudioStreamHandle.of(1)
    override fun pauseStream(handle: AudioStreamHandle) = Unit
    override fun resumeStream(handle: AudioStreamHandle) = Unit
    override fun stopStream(handle: AudioStreamHandle) = Unit
    override fun isStreamPlaying(handle: AudioStreamHandle): Boolean = false
    override fun setStreamVolume(handle: AudioStreamHandle, volume: Float) = Unit
    override fun playPlaylist(ids: List<String>, mode: PlaylistMode, repeat: Boolean, seed: Long) { playlistCalls++ }
    override fun nextTrack() = Unit
    override fun previousTrack() = Unit
    override fun stopPlaylist() = Unit
    override fun applyVolumes(volumes: AudioVolumes) { this.volumes = volumes }
    override fun clearCache() = Unit
    override fun close() { closeCalls++ }
}
