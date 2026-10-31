package org.oncraft.audio.openal

import java.io.IOException
import java.nio.ByteOrder
import org.lwjgl.openal.AL10
import org.lwjgl.system.MemoryUtil
import org.oncraft.audio.AudioPosition
import org.oncraft.audio.openal.decode.PcmDecoder

/** One streaming source. All methods must run on the OpenAL audio thread. */
class OpenAlStream(
    val soundId: String,
    val handleId: Long,
    val generation: Long,
    private val decoder: PcmDecoder,
    private val lease: SourceLease,
    private val sourcePool: SourcePool,
    position: AudioPosition?,
    initialGain: Float,
) {
    private val sourceId = lease.sourceId
    private val buffers = IntArray(BUFFER_COUNT)
    private var generatedBuffers = 0
    private var stopped = false

    var paused: Boolean = false
        private set
    var finished: Boolean = false
        private set
    private var eof = false

    init {
        try {
            val format = when (decoder.format.channels) {
                1 -> AL10.AL_FORMAT_MONO16
                2 -> AL10.AL_FORMAT_STEREO16
                else -> throw IOException("Unsupported channel count ${decoder.format.channels} in $soundId")
            }
            AL10.alSourcei(
                sourceId,
                AL10.AL_SOURCE_RELATIVE,
                if (position == null) AL10.AL_TRUE else AL10.AL_FALSE,
            )
            AL10.alSourcef(sourceId, AL10.AL_ROLLOFF_FACTOR, if (position == null) 0f else 1f)
            if (position != null) {
                AL10.alSource3f(sourceId, AL10.AL_POSITION, position.x, position.y, position.z)
            }
            AL10.alSourcef(sourceId, AL10.AL_GAIN, initialGain)

            for (index in 0 until BUFFER_COUNT) {
                val bufferId = AL10.alGenBuffers()
                check(bufferId != 0) { "OpenAL could not create a stream buffer for $soundId" }
                buffers[index] = bufferId
                generatedBuffers++
                val chunk = decoder.read(CHUNK_BYTES)
                if (chunk == null || chunk.isEmpty()) {
                    eof = true
                    break
                }
                uploadAndQueue(bufferId, chunk, format)
            }
            if (AL10.alGetSourcei(sourceId, AL10.AL_BUFFERS_QUEUED) == 0) {
                finished = true
            } else {
                AL10.alSourcePlay(sourceId)
            }
        } catch (failure: Throwable) {
            stop()
            throw failure
        }
    }

    fun pumpOne() {
        if (stopped || paused || finished) return
        val processed = AL10.alGetSourcei(sourceId, AL10.AL_BUFFERS_PROCESSED)
        if (processed > 0) {
            val bufferId = AL10.alSourceUnqueueBuffers(sourceId)
            val chunk = decoder.read(CHUNK_BYTES)
            if (chunk == null || chunk.isEmpty()) {
                eof = true
            } else {
                uploadAndQueue(bufferId, chunk, alFormat())
            }
        }

        val queued = AL10.alGetSourcei(sourceId, AL10.AL_BUFFERS_QUEUED)
        if (eof && queued == 0) {
            finished = true
            return
        }
        if (queued > 0 && AL10.alGetSourcei(sourceId, AL10.AL_SOURCE_STATE) != AL10.AL_PLAYING) {
            AL10.alSourcePlay(sourceId)
        }
    }

    fun pause() {
        if (stopped || finished || paused) return
        paused = true
        AL10.alSourcePause(sourceId)
    }

    fun resume() {
        if (stopped || finished || !paused) return
        paused = false
        if (AL10.alGetSourcei(sourceId, AL10.AL_BUFFERS_QUEUED) > 0) AL10.alSourcePlay(sourceId)
    }

    fun applyGain(gain: Float) {
        if (!stopped) AL10.alSourcef(sourceId, AL10.AL_GAIN, gain)
    }

    fun stop() {
        if (stopped) return
        stopped = true
        finished = true
        try {
            AL10.alSourceStop(sourceId)
            val queued = AL10.alGetSourcei(sourceId, AL10.AL_BUFFERS_QUEUED)
            repeat(queued) { AL10.alSourceUnqueueBuffers(sourceId) }
        } finally {
            try {
                repeat(generatedBuffers) { index -> AL10.alDeleteBuffers(buffers[index]) }
                AL10.alDeleteSources(sourceId)
            } finally {
                try {
                    decoder.close()
                } finally {
                    sourcePool.release(lease.key)
                }
            }
        }
    }

    private fun alFormat(): Int = when (decoder.format.channels) {
        1 -> AL10.AL_FORMAT_MONO16
        2 -> AL10.AL_FORMAT_STEREO16
        else -> throw IOException("Unsupported channel count ${decoder.format.channels} in $soundId")
    }

    private fun uploadAndQueue(bufferId: Int, pcm: ByteArray, format: Int) {
        val native = MemoryUtil.memAlloc(pcm.size)
        try {
            native.order(ByteOrder.LITTLE_ENDIAN)
            native.put(pcm)
            native.flip()
            AL10.alBufferData(bufferId, format, native, decoder.format.sampleRate)
        } finally {
            MemoryUtil.memFree(native)
        }
        AL10.alSourceQueueBuffers(sourceId, bufferId)
    }

    companion object {
        const val BUFFER_COUNT = 4
        private const val CHUNK_BYTES = 16 * 1024
    }
}
