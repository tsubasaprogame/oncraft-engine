package org.oncraft.audio.openal

import java.io.File
import java.util.concurrent.TimeUnit
import org.oncraft.audio.AudioEngine
import org.oncraft.audio.AudioPosition
import org.oncraft.audio.AudioStreamHandle
import org.oncraft.audio.PlaylistMode

private const val CLICK = "audio/ui/click.wav"
private const val MUSIC = "audio/ui/Bubble_Paff.mp3"

fun main() {
    check(File("content/assets", CLICK).isFile) { "Missing smoke fixture: $CLICK" }
    check(File("content/assets", MUSIC).isFile) { "Missing smoke fixture: $MUSIC" }

    var first = AudioStreamHandle.INVALID
    var second = AudioStreamHandle.INVALID
    var succeeded = false
    try {
        OpenAlBootstrap.install()
        AudioEngine.play(CLICK)
        first = AudioEngine.startStream(CLICK)
        second = AudioEngine.startStream(MUSIC, AudioPosition(1f, 0f, -1f))
        check(first != AudioStreamHandle.INVALID) { "First stream did not start" }
        check(second != AudioStreamHandle.INVALID) { "Second stream did not start" }

        Thread.sleep(50)
        AudioEngine.pauseStream(first)
        awaitState("first stream pause", false) { AudioEngine.isStreamPlaying(first) }
        AudioEngine.resumeStream(first)
        awaitState("first stream resume", true) { AudioEngine.isStreamPlaying(first) }

        AudioEngine.playPlaylist(
            ids = listOf("audio/ui/__missing_smoke_track__.mp3", MUSIC),
            mode = PlaylistMode.SEQUENTIAL,
            repeat = true,
            seed = 7L,
        )
        awaitState("playlist skip of broken track", true) { AudioEngine.isMusicPlaying() }
        check(AudioEngine.isStreamPlaying(second)) {
            "Independent stream stopped when playlist changed"
        }
        AudioEngine.nextTrack()
        AudioEngine.previousTrack()

        AudioEngine.setListener(
            position = AudioPosition.ZERO,
            forward = AudioPosition(0f, 0f, -1f),
            up = AudioPosition(0f, 1f, 0f),
        )
        AudioEngine.playAt(CLICK, AudioPosition(2f, 0f, -1f))
        AudioEngine.stopStream(second)
        awaitState("second stream stop", false) { AudioEngine.isStreamPlaying(second) }
        AudioEngine.stopStream(first)
        AudioEngine.stopPlaylist()
        succeeded = true
    } finally {
        AudioEngine.stopStream(first)
        AudioEngine.stopStream(second)
        AudioEngine.stopPlaylist()
        AudioEngine.close()
        AudioEngine.close()
    }
    if (succeeded) println("OPENAL_SMOKE_OK")
}

private fun awaitState(description: String, expected: Boolean, state: () -> Boolean) {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
    while (System.nanoTime() < deadline) {
        if (state() == expected) return
        Thread.sleep(10)
    }
    check(state() == expected) { "Timed out waiting for $description" }
}
