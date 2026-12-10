package org.oncraft.audio.openal.decode

import java.io.File
import java.io.IOException
import org.lwjgl.stb.STBVorbis
import org.oncraft.audio.pcm.PcmDecoder
import org.oncraft.audio.pcm.PcmFormat
import org.oncraft.audio.pcm.requirePcmChunkSize
import org.lwjgl.stb.STBVorbisInfo
import org.lwjgl.system.MemoryStack
import org.lwjgl.system.MemoryUtil

class OggDecoder(file: File) : PcmDecoder {
    private var handle = 0L
    override lateinit var format: PcmFormat
        private set

    init {
        MemoryStack.stackPush().use { stack ->
            val error = stack.mallocInt(1)
            handle = STBVorbis.stb_vorbis_open_filename(file.absolutePath, error, null)
            if (handle == 0L) throw IOException("Cannot open OGG: ${file.absolutePath}")
            val info = STBVorbisInfo.malloc(stack)
            STBVorbis.stb_vorbis_get_info(handle, info)
            if (info.channels() !in 1..2 || info.sample_rate() <= 0) {
                STBVorbis.stb_vorbis_close(handle)
                handle = 0L
                throw IOException("Unsupported OGG format")
            }
            format = PcmFormat(info.sample_rate(), info.channels())
        }
    }

    override fun read(maxBytes: Int): ByteArray? {
        requirePcmChunkSize(maxBytes)
        check(handle != 0L) { "Decoder is closed" }
        val samples = MemoryUtil.memAllocShort(maxBytes / 2)
        try {
            val frames = STBVorbis.stb_vorbis_get_samples_short_interleaved(handle, format.channels, samples)
            if (frames == 0) return null
            val sampleCount = frames * format.channels
            return ByteArray(sampleCount * 2).also { output ->
                for (index in 0 until sampleCount) {
                    val sample = samples.get(index).toInt() and 0xffff
                    output[index * 2] = (sample and 0xff).toByte()
                    output[index * 2 + 1] = (sample ushr 8).toByte()
                }
            }
        } finally {
            MemoryUtil.memFree(samples)
        }
    }

    override fun close() {
        if (handle == 0L) return
        STBVorbis.stb_vorbis_close(handle)
        handle = 0L
    }
}
