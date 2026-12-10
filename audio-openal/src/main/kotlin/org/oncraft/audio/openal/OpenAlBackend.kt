package org.oncraft.audio.openal

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteOrder
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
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

        data class PlayMusic(val id: String) : Command
        data object StopMusic : Command
        data class PlayLoop(val id: String) : Command
        data class StopLoop(val id: String) : Command
        data object StopAllLoops : Command
        data class PlayLoopAt(val key: String, val soundId: String, val position: AudioPosition) : Command
        data class SetLoopPosition(val key: String, val position: AudioPosition) : Command
        data class StopLoopAt(val key: String) : Command
        data class StartStream(
            val id: String,
            val position: AudioPosition?,
            val result: CompletableFuture<AudioStreamHandle>,
        ) : Command

        data class PauseStream(val handleId: Long) : Command
        data class ResumeStream(val handleId: Long) : Command
        data class StopStream(val handleId: Long) : Command
        data class SetStreamVolume(val handleId: Long, val volume: Float) : Command
        data class PlayPlaylist(
            val ids: List<String>,
            val mode: PlaylistMode,
            val repeat: Boolean,
            val seed: Long,
        ) : Command

        data object NextTrack : Command
        data object PreviousTrack : Command
        data object StopPlaylist : Command
        data class ApplyVolumes(val volumes: AudioVolumes) : Command
        data object ClearCache : Command
        data object Close : Command
    }

    private data class ActiveSource(
        val lease: SourceLease,
        val streamVolume: Float = 1f,
    )

    private data class StreamEntry(
        val generation: Long,
        val stream: OpenAlStream,
        var streamVolume: Float = 1f,
    )

    private data class StreamState(
        val generation: Long,
        val playing: Boolean,
    )

    private val commands = BoundedCommandQueue<Command>(COMMAND_QUEUE_CAPACITY)
    private val closed = AtomicBoolean(false)
    private val initialized = CountDownLatch(1)
    private val audioThread = Thread(::runAudioLoop, "oncraft-openal").apply { isDaemon = true }
    private val musicPlaying = AtomicBoolean(false)
    private val streamStates = ConcurrentHashMap<Long, StreamState>()
    private val lastQueueWarningNanos = AtomicLong(0L)

    @Volatile
    private var initializationFailure: Throwable? = null

    private var context: OpenAlContext? = null
    private val sourcePool = SourcePool()
    private val bufferCache = BufferCache()
    private val activeSources = LinkedHashMap<Long, ActiveSource>()
    private val loops = LoopRegistry()
    private val streams = LinkedHashMap<Long, StreamEntry>()
    private val streamScheduler = StreamScheduler<OpenAlStream>()
    private var nextHandleId = 1L
    private var nextGeneration = 1L
    private var musicStream: OpenAlStream? = null
    private var musicGeneration = 0L
    private var playlist: PlaylistController? = null
    private var currentMusicId: String? = null
    private var volumes = AudioVolumes()
    private var lastPoolWarningNanos = 0L

    override fun play(id: String) = submit(Command.Play(id, null))

    override fun playAt(id: String, position: AudioPosition) = submit(Command.Play(id, position))

    override fun setListener(position: AudioPosition, forward: AudioPosition, up: AudioPosition) =
        submit(Command.SetListener(position, forward, up))

    override fun playMusic(id: String) = submit(Command.PlayMusic(id))

    override fun stopMusic() = submit(Command.StopMusic)

    override fun isMusicPlaying(): Boolean = musicPlaying.get()

    override fun playLoop(id: String) = submit(Command.PlayLoop(id))

    override fun stopLoop(id: String) = submit(Command.StopLoop(id))

    override fun stopAllLoops() = submit(Command.StopAllLoops)

    override fun playLoopAt(key: String, soundId: String, position: AudioPosition) =
        submit(Command.PlayLoopAt(key, soundId, position))

    override fun setLoopPosition(key: String, position: AudioPosition) =
        submit(Command.SetLoopPosition(key, position))

    override fun stopLoopAt(key: String) = submit(Command.StopLoopAt(key))

    override fun startStream(id: String, position: AudioPosition?): AudioStreamHandle {
        if (closed.get()) return AudioStreamHandle.INVALID
        val result = CompletableFuture<AudioStreamHandle>()
        if (!offerCommand(Command.StartStream(id, position, result)) || closed.get()) {
            return AudioStreamHandle.INVALID
        }
        return try {
            result.get(START_STREAM_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        } catch (_: TimeoutException) {
            if (result.cancel(false)) AudioStreamHandle.INVALID else result.getNow(AudioStreamHandle.INVALID)
        } catch (interrupted: InterruptedException) {
            result.cancel(false)
            Thread.currentThread().interrupt()
            AudioStreamHandle.INVALID
        } catch (_: Exception) {
            result.cancel(false)
            AudioStreamHandle.INVALID
        }
    }

    override fun pauseStream(handle: AudioStreamHandle) = submit(Command.PauseStream(handle.id))

    override fun resumeStream(handle: AudioStreamHandle) = submit(Command.ResumeStream(handle.id))

    override fun stopStream(handle: AudioStreamHandle) = submit(Command.StopStream(handle.id))

    override fun isStreamPlaying(handle: AudioStreamHandle): Boolean =
        handle != AudioStreamHandle.INVALID && streamStates[handle.id]?.playing == true

    override fun setStreamVolume(handle: AudioStreamHandle, volume: Float) =
        submit(Command.SetStreamVolume(handle.id, volume))

    override fun playPlaylist(ids: List<String>, mode: PlaylistMode, repeat: Boolean, seed: Long) =
        submit(Command.PlayPlaylist(ids.toList(), mode, repeat, seed))

    override fun nextTrack() = submit(Command.NextTrack)

    override fun previousTrack() = submit(Command.PreviousTrack)

    override fun stopPlaylist() = submit(Command.StopPlaylist)

    override fun applyVolumes(volumes: AudioVolumes) = submit(Command.ApplyVolumes(volumes))

    override fun clearCache() = submit(Command.ClearCache)

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        val evicted = commands.offerEssential(Command.Close)
        if (evicted is Command.StartStream) {
            evicted.result.complete(AudioStreamHandle.INVALID)
        }
        if (Thread.currentThread() !== audioThread) {
            try {
                audioThread.join(TimeUnit.SECONDS.toMillis(5))
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    private fun submit(command: Command) {
        offerCommand(command)
    }

    private fun offerCommand(command: Command): Boolean {
        if (closed.get()) return false
        if (commands.offer(command)) return true
        warnQueueRejected(command)
        return false
    }

    private fun warnQueueRejected(command: Command) {
        val now = System.nanoTime()
        val previous = lastQueueWarningNanos.get()
        if (now - previous < TimeUnit.SECONDS.toNanos(1)) return
        if (lastQueueWarningNanos.compareAndSet(previous, now)) {
            System.err.println("OpenAL: command queue full, dropped ${command.javaClass.simpleName}")
        }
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
                pumpStreams()
                pumpMusic()
            }
        } catch (failure: Throwable) {
            initializationFailure = failure
        } finally {
            initialized.countDown()
            try {
                streams.values.map { it.stream.handleId to it.generation }.forEach { (handleId, generation) ->
                    removeStream(handleId, generation)
                }
                stopMusicOnAudioThread()
                activeSources.values.toList().forEach { removeSource(it.lease) }
                bufferCache.clear().forEach(AL10::alDeleteBuffers)
            } finally {
                streamStates.clear()
                musicPlaying.set(false)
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
                is Command.PlayMusic -> playMusicOnAudioThread(command.id)
                Command.StopMusic -> stopMusicOnAudioThread()
                is Command.PlayLoop -> startLoop(command.id)
                is Command.StopLoop -> stopLoopOnAudioThread(command.id)
                Command.StopAllLoops -> activeSources.values
                    .filter { it.lease.kind == SourceKind.LOOP }
                    .map { it.lease }
                    .forEach(::removeSource)
                is Command.PlayLoopAt -> startKeyedLoop(command.key, command.soundId, command.position)
                is Command.SetLoopPosition -> setKeyedLoopPosition(command.key, command.position)
                is Command.StopLoopAt -> loops.removeKeyed(command.key)?.let { entry ->
                    activeSources[entry.leaseKey]?.let { removeSource(it.lease) }
                }
                is Command.StartStream -> startStreamOnAudioThread(command)
                is Command.PauseStream -> pauseStreamOnAudioThread(command.handleId)
                is Command.ResumeStream -> resumeStreamOnAudioThread(command.handleId)
                is Command.StopStream -> streams[command.handleId]?.let {
                    removeStream(command.handleId, it.generation)
                }
                is Command.SetStreamVolume -> setStreamVolumeOnAudioThread(command.handleId, command.volume)
                is Command.PlayPlaylist -> playPlaylistOnAudioThread(command)
                Command.NextTrack -> nextTrackOnAudioThread()
                Command.PreviousTrack -> previousTrackOnAudioThread()
                Command.StopPlaylist -> stopMusicOnAudioThread()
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

    private fun startStreamOnAudioThread(command: Command.StartStream) {
        if (command.result.isCancelled) return
        val handleId = nextHandleId++
        val generation = nextGeneration++
        val handle = AudioStreamHandle.of(handleId)
        try {
            val stream = createStream(
                id = command.id,
                kind = SourceKind.STREAM,
                handleId = handleId,
                generation = generation,
                position = command.position,
            )
            if (stream == null) {
                command.result.complete(AudioStreamHandle.INVALID)
                return
            }
            if (command.result.isCancelled) {
                stream.stop()
                return
            }
            streams[handleId] = StreamEntry(generation, stream)
            streamScheduler.add(handleId, generation, stream)
            streamStates[handleId] = StreamState(generation, playing = true)
            if (!command.result.complete(handle)) {
                removeStream(handleId, generation)
            }
        } catch (failure: Exception) {
            warn("could not start stream ${command.id}", failure)
            command.result.complete(AudioStreamHandle.INVALID)
        } catch (failure: LinkageError) {
            warn("could not start native stream ${command.id}", failure)
            command.result.complete(AudioStreamHandle.INVALID)
        }
    }

    private fun pauseStreamOnAudioThread(handleId: Long) {
        val entry = streams[handleId] ?: return
        entry.stream.pause()
        streamStates[handleId] = StreamState(entry.generation, playing = false)
        streamScheduler.pause(handleId)
    }

    private fun resumeStreamOnAudioThread(handleId: Long) {
        val entry = streams[handleId] ?: return
        entry.stream.resume()
        streamStates[handleId] = StreamState(entry.generation, playing = true)
        streamScheduler.resume(handleId)
    }

    private fun setStreamVolumeOnAudioThread(handleId: Long, volume: Float) {
        val entry = streams[handleId] ?: return
        entry.streamVolume = volume
        entry.stream.applyGain(AudioGain.effectiveGain(entry.stream.soundId, volumes, volume))
    }

    private fun removeStream(handleId: Long, generation: Long) {
        val entry = streams[handleId] ?: return
        if (entry.generation != generation) return
        streams.remove(handleId)
        streamScheduler.remove(handleId, generation)
        entry.stream.stop()
        streamStates.remove(handleId)
    }

    private fun pumpStreams() {
        val pumped = HashSet<Long>()
        repeat(streams.size) {
            val scheduled = streamScheduler.nextActive() ?: return
            if (!pumped.add(scheduled.handleId)) return
            val entry = streams[scheduled.handleId] ?: return
            if (entry.generation != scheduled.generation) return
            try {
                entry.stream.pumpOne()
                if (entry.stream.finished) removeStream(scheduled.handleId, scheduled.generation)
            } catch (failure: Exception) {
                warn("stream ${entry.stream.soundId} failed", failure)
                removeStream(scheduled.handleId, scheduled.generation)
            } catch (failure: LinkageError) {
                warn("native stream ${entry.stream.soundId} failed", failure)
                removeStream(scheduled.handleId, scheduled.generation)
            }
        }
    }

    private fun playMusicOnAudioThread(id: String) {
        if (currentMusicId == id && musicStream != null) return
        playlist = PlaylistController(listOf(id), PlaylistMode.SEQUENTIAL, repeat = false, seed = 0L)
        startCurrentMusicTrack()
    }

    private fun playPlaylistOnAudioThread(command: Command.PlayPlaylist) {
        if (command.ids.isEmpty()) return
        playlist = PlaylistController(command.ids, command.mode, command.repeat, command.seed)
        startCurrentMusicTrack()
    }

    private fun startCurrentMusicTrack() {
        val controller = playlist ?: return
        var attempts = 0
        while (attempts < controller.size) {
            val id = controller.current()
            stopMusicStreamOnly()
            currentMusicId = id
            try {
                val stream = createStream(
                    id = id,
                    kind = SourceKind.MUSIC,
                    handleId = MUSIC_HANDLE_ID,
                    generation = musicGeneration,
                    position = null,
                ) ?: throw IOException("No OpenAL source available for music $id")
                musicStream = stream
                musicPlaying.set(true)
                return
            } catch (failure: Exception) {
                warn("could not play music $id", failure)
                attempts++
                if (attempts < controller.size && controller.next() == null) break
            } catch (failure: LinkageError) {
                warn("could not play native music $id", failure)
                attempts++
                if (attempts < controller.size && controller.next() == null) break
            }
        }
        stopMusicOnAudioThread()
    }

    private fun pumpMusic() {
        val stream = musicStream ?: return
        try {
            stream.pumpOne()
            if (stream.finished) advanceMusic()
        } catch (failure: Exception) {
            warn("music ${stream.soundId} failed", failure)
            advanceMusic()
        } catch (failure: LinkageError) {
            warn("native music ${stream.soundId} failed", failure)
            advanceMusic()
        }
    }

    private fun advanceMusic() {
        val controller = playlist ?: return
        if (controller.next() == null) stopMusicOnAudioThread() else startCurrentMusicTrack()
    }

    private fun nextTrackOnAudioThread() = advanceMusic()

    private fun previousTrackOnAudioThread() {
        val controller = playlist ?: return
        controller.previous()
        startCurrentMusicTrack()
    }

    private fun stopMusicOnAudioThread() {
        playlist = null
        stopMusicStreamOnly()
    }

    private fun stopMusicStreamOnly() {
        musicGeneration++
        musicStream?.stop()
        musicStream = null
        currentMusicId = null
        musicPlaying.set(false)
    }

    private fun createStream(
        id: String,
        kind: SourceKind,
        handleId: Long,
        generation: Long,
        position: AudioPosition?,
    ): OpenAlStream? {
        val decoder = DecoderFactory.open(audioFile(id))
        val sourceId = AL10.alGenSources()
        if (sourceId == 0) {
            decoder.close()
            throw IOException("OpenAL could not create a source for $id")
        }
        return when (val acquired = sourcePool.acquire(id, kind, sourceId)) {
            AcquireResult.Rejected -> {
                AL10.alDeleteSources(sourceId)
                decoder.close()
                warnPoolRejected(id)
                null
            }
            is AcquireResult.Acquired -> {
                acquired.evicted?.let(::removeSource)
                OpenAlStream(
                    soundId = id,
                    handleId = handleId,
                    generation = generation,
                    decoder = decoder,
                    lease = acquired.lease,
                    sourcePool = sourcePool,
                    position = position,
                    initialGain = AudioGain.effectiveGain(id, volumes),
                )
            }
        }
    }

    private fun startLoop(id: String) {
        if (loops.global(id) != null) return
        val lease = startBufferedSource(id, SourceKind.LOOP, position = null, looping = true) ?: return
        loops.putGlobal(id, lease.key)
    }

    private fun startKeyedLoop(key: String, soundId: String, position: AudioPosition) {
        val previous = loops.keyed(key)
        if (previous?.soundId == soundId) return
        previous?.let { entry ->
            loops.removeKeyed(key)
            activeSources[entry.leaseKey]?.let { removeSource(it.lease) }
        }
        val lease = startBufferedSource(soundId, SourceKind.LOOP, position, looping = true) ?: return
        loops.putKeyed(key, soundId, lease.key)
    }

    private fun stopLoopOnAudioThread(id: String) {
        val global = loops.global(id) ?: return
        activeSources[global.leaseKey]?.let { removeSource(it.lease) }
    }

    private fun setKeyedLoopPosition(key: String, position: AudioPosition) {
        val entry = loops.keyed(key) ?: return
        val source = activeSources[entry.leaseKey] ?: return
        AL10.alSource3f(source.lease.sourceId, AL10.AL_POSITION, position.x, position.y, position.z)
    }

    private fun startBufferedSource(
        id: String,
        kind: SourceKind,
        position: AudioPosition?,
        looping: Boolean,
    ): SourceLease? {
        val bufferId = bufferFor(id)
        val sourceId = AL10.alGenSources()
        check(sourceId != 0) { "OpenAL could not create a source for $id" }

        return when (val acquired = sourcePool.acquire(id, kind, sourceId)) {
            AcquireResult.Rejected -> {
                AL10.alDeleteSources(sourceId)
                warnPoolRejected(id)
                null
            }
            is AcquireResult.Acquired -> {
                acquired.evicted?.let(::removeSource)
                val active = ActiveSource(acquired.lease)
                activeSources[acquired.lease.key] = active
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
                    acquired.lease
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
        bufferCache.put(id, bufferId).forEach(AL10::alDeleteBuffers)
        return bufferCache.bufferId(id) ?: error("OpenAL buffer cache lost $id")
    }

    private data class DecodedSound(
        val pcm: ByteArray,
        val sampleRate: Int,
        val channels: Int,
    )

    private fun decodeFile(id: String): DecodedSound {
        DecoderFactory.open(audioFile(id)).use { decoder ->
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

    private fun audioFile(id: String): File {
        val root = System.getProperty("oncraft.assets.dir") ?: "content/assets"
        return File(root, id)
    }

    private fun removeSource(lease: SourceLease) {
        activeSources.remove(lease.key)
        loops.removeLease(lease.key)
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
            orientation.put(floatArrayOf(forward.x, forward.y, forward.z, up.x, up.y, up.z))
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
        streams.values.forEach { entry ->
            entry.stream.applyGain(
                AudioGain.effectiveGain(entry.stream.soundId, volumes, entry.streamVolume),
            )
        }
        musicStream?.let { stream ->
            stream.applyGain(AudioGain.effectiveGain(stream.soundId, volumes))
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
        private const val COMMAND_QUEUE_CAPACITY = 1024
        private const val MAX_COMMANDS_PER_ROUND = 64
        private const val COMMAND_WAIT_MILLIS = 10L
        private const val START_STREAM_TIMEOUT_SECONDS = 2L
        private const val MUSIC_HANDLE_ID = -1L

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
