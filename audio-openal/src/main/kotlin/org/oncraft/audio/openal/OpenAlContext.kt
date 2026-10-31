package org.oncraft.audio.openal

import java.nio.IntBuffer
import org.lwjgl.openal.AL
import org.lwjgl.openal.ALC
import org.lwjgl.openal.ALC10

/** Owns the native device and context. Must be used on the audio thread only. */
class OpenAlContext private constructor(
    private val device: Long,
    private val context: Long,
) : AutoCloseable {
    private var closed = false

    override fun close() {
        if (closed) return
        closed = true
        ALC10.alcMakeContextCurrent(0L)
        if (context != 0L) ALC10.alcDestroyContext(context)
        if (device != 0L) ALC10.alcCloseDevice(device)
    }

    companion object {
        fun open(): OpenAlContext {
            val device = ALC10.alcOpenDevice(null as CharSequence?)
            check(device != 0L) { "OpenAL could not open the default audio device" }

            var context = 0L
            try {
                context = ALC10.alcCreateContext(device, null as IntBuffer?)
                check(context != 0L) { "OpenAL could not create an audio context" }
                check(ALC10.alcMakeContextCurrent(context)) {
                    "OpenAL could not make the audio context current"
                }
                val alcCapabilities = ALC.createCapabilities(device)
                AL.createCapabilities(alcCapabilities)
                return OpenAlContext(device, context)
            } catch (failure: Throwable) {
                ALC10.alcMakeContextCurrent(0L)
                if (context != 0L) ALC10.alcDestroyContext(context)
                ALC10.alcCloseDevice(device)
                throw failure
            }
        }
    }
}
