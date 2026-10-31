package org.oncraft.audio.openal

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.lwjgl.openal.AL10
import org.lwjgl.system.MemoryUtil
import org.oncraft.audio.AudioBackend
import org.oncraft.audio.AudioPosition
import org.oncraft.audio.AudioStreamHandle
import org.oncraft.audio.AudioVolumes
import org.oncraft.audio.PlaylistMode
import org.oncraft.audio.openal.decode.DecoderFactory

class OpenAlBackend private constructor() : AudioBackend {
    private sealed interface Command {
        data class Play(val id: String, val position: AudioPosition?) : Command
        data class SetListener(
            val position: AudioPosition,
            val forward: AudioPosition,
            val up: AudioPosition,
        ) : Command

        data class PlayLoop(val id: String) : Command
        data class StopLoop(val id: String) : Command
        data object StopAllLoops : Command
        data class ApplyVolumes(val volumes: AudioVolumes) : Command
        data object ClearCache : Command
        data object Close : Command
    }

    private data class ActiveSource(
        val lease: SourceLease,
        val streamVolume: Float = 1f,
    )

    private val commands = LinkedBlockingQueue<Command>()
    private val closed = AtomicBoolean(false)
    private val initialized = CountDownLatch(1)
    private val audioThread = Thread(::runAudioLoop, "oncraft-openal").apply { isDaemon = true }

    @Volatile
    private var initializationFailure: Throwable? = null

    private var context: OpenAlContext? = null
    private val sourcePool = SourcePool()
    private val bufferCache = BufferCache()
    private val activeSources = LinkedHashMap<Long, ActiveSource>()
    private val loops = LinkedHashMap<String, Long>()
    private var volumes = AudioVolumes()
    private var lastPoolWarningNanos = 0L

    override fun play(id: String) = submit(Command.Play(id, null))

    override fun playAt(id: String, position: AudioPosition) = submit(Command.Play(id, position))

    override fun setListener(position: AudioPosition, forward: AudioPosition, up: AudioPosition) =
        submit(Command.SetListener(position, forward, up))

    override fun playMusic(id: String) = Unit

    override fun stopMusic() = Unit

    override fun isMusicPlaying(): Boolean = false

    override fun playLoop(id: String) = submit(Command.PlayLoop(id))

    override fun stopLoop(id: String) = submit(Command.StopLoop(id))

    override fun stopAllLoops() = submit(Command.StopAllLoops)

    override fun startStream(id: String, position: AudioPosition?): AudioStreamHandle =
        AudioStreamHandle.INVALID

    override fun pauseStream(handle: AudioStreamHandle) = Unit

    override fun resumeStream(handle: AudioStreamHandle) = Unit

    override fun stopStream(handle: AudioStreamHandle) = Unit

    override fun isStreamPlaying(handle: AudioStreamHandle): Boolean = false

    override fun setStreamVolume(handle: AudioStreamHandle, volume: Float) = Unit

    override fun playPlaylist(ids: List<String>, mode: PlaylistMode, repeat: Boolean, seed: Long) = Unit

    override fun nextTrack() = Unit

    override fun previousTrack() = Unit

    override fun stopPlaylist() = Unit

    override fun applyVolumes(volumes: AudioVolumes) = submit(Command.ApplyVolumes(volumes))

    override fun clearCache() = submit(Command.ClearCache)

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        commands.offer(Command.Close)
        if (Thread.currentThread() !== audioThread) {
            try {
                audioThread.join(TimeUnit.SECONDS.toMillis(5))
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    private fun submit(command: Command) {
        if (!closed.get()) commands.offer(command)
    }

    private fun runAudioLoop() {
        try {
            context = OpenAlContext.open()
            initialized.countDown()
            while (true) {
                var processed = 0
                while (processed < MAX_COMMANDS_PER_ROUND) {
                    val command = if (processed == 0) {
                        commands.poll(COMMAND_WAIT_MILLIS, TimeUnit.MILLISECONDS)
                    } else {
                        commands.poll()
                    } ?: break
                    if (command == Command.Close) return
                    execute(command)
                    processed++
                }
                reapFinishedEffects()
            }
        } catch (failure: Throwable) {
            initializationFailure = failure
        } finally {
            initialized.countDown()
            try {
                activeSources.values.toList().forEach { removeSource(it.lease) }
                bufferCache.clear().forEach(AL10::alDeleteBuffers)
            } finally {
                context?.close()
                context = null
            }
        }
    }

    private fun execute(command: Command) {
        try {
            when (command) {
                is Command.Play -> startBufferedSource(
                    id = command.id,
                    kind = SourceKind.SHORT,
                    position = command.position,
                    looping = false,
                )
                is Command.SetListener -> setListenerOnAudioThread(
                    command.position,
                    command.forward,
                    command.up,
                )
                is Command.PlayLoop -> startLoop(command.id)
                is Command.StopLoop -> stopLoopOnAudioThread(command.id)
                Command.StopAllLoops -> activeSources.values
                    .filter { it.lease.kind == SourceKind.LOOP }
                    .map { it.lease }
                    .forEach(::removeSource)
                is Command.ApplyVolumes -> applyVolumesOnAudioThread(command.volumes)
                Command.ClearCache -> bufferCache.clearUnused().forEach(AL10::alDeleteBuffers)
                Command.Close -> Unit
            }
        } catch (failure: Exception) {
            warn("command failed", failure)
        } catch (failure: LinkageError) {
            warn("native call failed", failure)
        }
    }

    private fun startLoop(id: String) {
        if (loops.containsKey(id)) return
        startBufferedSource(id, SourceKind.LOOP, position = null, looping = true)
    }

    private fun stopLoopOnAudioThread(id: String) {
        val key = loops[id] ?: return
        activeSources[key]?.let { removeSource(it.lease) }
    }

    private fun startBufferedSource(
        id: String,
        kind: SourceKind,
        position: AudioPosition?,
        looping: Boolean,
    ) {
        val bufferId = bufferFor(id)
        val sourceId = AL10.alGenSources()
        check(sourceId != 0) { "OpenAL could not create a source for $id" }

        when (val acquired = sourcePool.acquire(id, kind, sourceId)) {
            AcquireResult.Rejected -> {
                AL10.alDeleteSources(sourceId)
                warnPoolRejected(id)
            }
            is AcquireResult.Acquired -> {
                acquired.evicted?.let(::removeSource)
                val active = ActiveSource(acquired.lease)
                activeSources[acquired.lease.key] = active
                if (kind == SourceKind.LOOP) loops[id] = acquired.lease.key
                bufferCache.retain(id)
                try {
                    AL10.alSourcei(sourceId, AL10.AL_BUFFER, bufferId)
                    AL10.alSourcei(sourceId, AL10.AL_LOOPING, if (looping) AL10.AL_TRUE else AL10.AL_FALSE)
                    AL10.alSourcei(
                        sourceId,
                        AL10.AL_SOURCE_RELATIVE,
                        if (position == null) AL10.AL_TRUE else AL10.AL_FALSE,
                    )
                    AL10.alSourcef(sourceId, AL10.AL_ROLLOFF_FACTOR, if (position == null) 0f else 1f)
                    if (position != null) {
                        AL10.alSource3f(sourceId, AL10.AL_POSITION, position.x, position.y, position.z)
                    }
                    AL10.alSourcef(sourceId, AL10.AL_GAIN, gainFor(active))
                    AL10.alSourcePlay(sourceId)
                } catch (failure: Throwable) {
                    removeSource(acquired.lease)
                    throw failure
                }
            }
        }
    }

    private fun bufferFor(id: String): Int {
        bufferCache.bufferId(id)?.let { return it }
        val decoded = decodeFile(id)
        val bufferId = AL10.alGenBuffers()
        check(bufferId != 0) { "OpenAL could not create a buffer for $id" }

        val native = MemoryUtil.memAlloc(decoded.pcm.size)
        try {
            native.order(ByteOrder.LITTLE_ENDIAN)
            native.put(decoded.pcm)
            native.flip()
            val format = when (decoded.channels) {
                1 -> AL10.AL_FORMAT_MONO16
                2 -> AL10.AL_FORMAT_STEREO16
                else -> throw IOException("Unsupported channel count ${decoded.channels} in $id")
            }
            AL10.alBufferData(bufferId, format, native, decoded.sampleRate)
        } catch (failure: Throwable) {
            AL10.alDeleteBuffers(bufferId)
            throw failure
        } finally {
            MemoryUtil.memFree(native)
        }
        bufferCache.put(id, bufferId)
        return bufferCache.bufferId(id)
            ?: error("OpenAL buffer cache lost $id")
    }

    private data class DecodedSound(
        val pcm: ByteArray,
        val sampleRate: Int,
        val channels: Int,
    )

    private fun decodeFile(id: String): DecodedSound {
        val root = System.getProperty("oncraft.assets.dir") ?: "content/assets"
        val file = File(root, id)
        DecoderFactory.open(file).use { decoder ->
            val output = ByteArrayOutputStream()
            while (true) {
                val chunk = decoder.read(CHUNK_BYTES) ?: break
                output.write(chunk)
            }
            val pcm = output.toByteArray()
            if (pcm.isEmpty()) throw IOException("Audio file is empty: $id")
            return DecodedSound(pcm, decoder.format.sampleRate, decoder.format.channels)
        }
    }

    private fun removeSource(lease: SourceLease) {
        activeSources.remove(lease.key)
        if (lease.kind == SourceKind.LOOP) loops.remove(lease.soundId, lease.key)
        AL10.alSourceStop(lease.sourceId)
        AL10.alDeleteSources(lease.sourceId)
        bufferCache.release(lease.soundId)
        sourcePool.release(lease.key)
    }

    private fun reapFinishedEffects() {
        activeSources.values
            .filter {
                it.lease.kind == SourceKind.SHORT &&
                    AL10.alGetSourcei(it.lease.sourceId, AL10.AL_SOURCE_STATE) != AL10.AL_PLAYING
            }
            .map { it.lease }
            .forEach(::removeSource)
    }

    private fun setListenerOnAudioThread(
        position: AudioPosition,
        forward: AudioPosition,
        up: AudioPosition,
    ) {
        AL10.alListener3f(AL10.AL_POSITION, position.x, position.y, position.z)
        val orientation = MemoryUtil.memAllocFloat(6)
        try {
            orientation.put(
                floatArrayOf(forward.x, forward.y, forward.z, up.x, up.y, up.z),
            )
            orientation.flip()
            AL10.alListenerfv(AL10.AL_ORIENTATION, orientation)
        } finally {
            MemoryUtil.memFree(orientation)
        }
    }

    private fun applyVolumesOnAudioThread(newVolumes: AudioVolumes) {
        volumes = newVolumes
        activeSources.values.forEach { active ->
            AL10.alSourcef(active.lease.sourceId, AL10.AL_GAIN, gainFor(active))
        }
    }

    private fun gainFor(active: ActiveSource): Float =
        AudioGain.effectiveGain(active.lease.soundId, volumes, active.streamVolume)

    private fun warnPoolRejected(id: String) {
        val now = System.nanoTime()
        if (now - lastPoolWarningNanos >= TimeUnit.SECONDS.toNanos(1)) {
            lastPoolWarningNanos = now
            System.err.println("OpenAL: no free source for $id")
        }
    }

    private fun warn(operation: String, failure: Throwable) {
        System.err.println("OpenAL: $operation: ${failure.message ?: failure.javaClass.simpleName}")
    }

    companion object {
        private const val CHUNK_BYTES = 16 * 1024
        private const val MAX_COMMANDS_PER_ROUND = 64
        private const val COMMAND_WAIT_MILLIS = 10L

        fun create(): OpenAlBackend {
            val backend = OpenAlBackend()
            backend.audioThread.start()
            val ready = try {
                backend.initialized.await(5, TimeUnit.SECONDS)
            } catch (interrupted: InterruptedException) {
                Thread.currentThread().interrupt()
                backend.close()
                throw IllegalStateException("Interrupted while starting OpenAL", interrupted)
            }
            if (!ready) {
                backend.close()
                throw IllegalStateException("OpenAL initialization timed out")
            }
            backend.initializationFailure?.let { failure ->
                backend.close()
                throw IllegalStateException("OpenAL initialization failed", failure)
            }
            return backend
        }
    }
}
