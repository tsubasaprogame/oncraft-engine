package org.oncraft.audio.openal.decode

import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale

/**
 * Lazily loads the permissive MP3/FLAC native codec library bundled in this
 * module's resources (`native/<os>-<arch>/oncraft_audio_codecs.*`).
 *
 * The library is extracted once per content hash into the user temp directory
 * and loaded with [System.load]. Every failure (unsupported platform, missing
 * resource, extraction error, missing JNI symbol) is cached as "unavailable"
 * with a reason; the decoder providers are then filtered out by the registry
 * and MP3/FLAC behave like an unsupported codec instead of crashing.
 *
 * The OpenAL thread model is unaffected: decoding runs on the calling thread,
 * exactly like the previous pure-JVM decoders, and returns plain PCM buffers.
 */
internal object NativeAudioCodecs {
    private const val RESOURCE_ROOT = "native"
    private const val LIBRARY_BASE_NAME = "oncraft_audio_codecs"

    private val lock = Any()

    @Volatile
    private var state: State = State.Uninitialised

    fun isAvailable(): Boolean = ensureLoaded() is State.Ready

    fun failureReason(): String? = (ensureLoaded() as? State.Unavailable)?.reason

    fun version(): String? = (ensureLoaded() as? State.Ready)?.version

    fun decodeMp3(bytes: ByteArray): ByteArray = decode("MP3", bytes) { decodeMp3Native(it) }

    fun decodeFlac(bytes: ByteArray): ByteArray = decode("FLAC", bytes) { decodeFlacNative(it) }

    private fun decode(codec: String, bytes: ByteArray, native: (ByteArray) -> ByteArray?): ByteArray {
        val current = ensureLoaded()
        if (current is State.Unavailable) {
            throw IOException("Native $codec decoder is unavailable: ${current.reason}")
        }
        return native(bytes) ?: throw IOException("Native $codec decoder returned no PCM data")
    }

    private fun ensureLoaded(): State = when (val current = state) {
        is State.Ready -> current
        is State.Unavailable -> current
        State.Uninitialised -> synchronized(lock) {
            when (val loaded = state) {
                is State.Ready -> loaded
                is State.Unavailable -> loaded
                State.Uninitialised -> load().also { state = it }
            }
        }
    }

    private fun load(): State {
        val platform = platformId()
            ?: return unavailable(
                "native audio codecs are built for Windows, Linux and macOS on x86_64/aarch64 only " +
                    "(os=${System.getProperty("os.name")}, arch=${System.getProperty("os.arch")})",
            )
        val fileName = libraryFileName(platform)
        val resource = "/$RESOURCE_ROOT/$platform/$fileName"
        val stream = NativeAudioCodecs::class.java.getResourceAsStream(resource)
            ?: return unavailable(
                "native audio codec library is not bundled ($resource); " +
                    "build it with :audio-openal:buildNativeAudioCodecs (requires Rust/cargo)",
            )

        return try {
            val bytes = stream.use { it.readBytes() }
            if (bytes.isEmpty()) throw IOException("bundled native audio codec library is empty")
            val extracted = extract(bytes, fileName)
            System.load(extracted.toAbsolutePath().toString())
            val loadedVersion = nativeVersion()
            if (loadedVersion.isBlank()) throw UnsatisfiedLinkError("nativeVersion returned a blank version")
            State.Ready(loadedVersion)
        } catch (error: Throwable) {
            if (error is VirtualMachineError || error is ThreadDeath) throw error
            unavailable(error.message?.takeIf { it.isNotBlank() } ?: error::class.java.name)
        }
    }

    private fun extract(bytes: ByteArray, fileName: String): Path {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
        val directory = Path.of(System.getProperty("java.io.tmpdir"), "oncraft-audio-codecs", digest)
        Files.createDirectories(directory)
        val target = directory.resolve(fileName)
        if (Files.isRegularFile(target) && Files.size(target) == bytes.size.toLong()) return target

        val temporary = Files.createTempFile(directory, fileName, ".tmp")
        try {
            Files.write(temporary, bytes)
            try {
                Files.move(
                    temporary,
                    target,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temporary)
        }
        return target
    }

    private fun platformId(): String? {
        val os = System.getProperty("os.name").lowercase(Locale.ROOT)
        val arch = System.getProperty("os.arch").lowercase(Locale.ROOT)
        val osName = when {
            os.contains("win") -> "windows"
            os.contains("mac") || os.contains("darwin") -> "macos"
            os.contains("linux") -> "linux"
            else -> return null
        }
        val archName = when (arch) {
            "amd64", "x86_64", "x86-64" -> "x86_64"
            "aarch64", "arm64" -> "aarch64"
            else -> return null
        }
        return "$osName-$archName"
    }

    private fun libraryFileName(platform: String): String = when {
        platform.startsWith("windows-") -> "$LIBRARY_BASE_NAME.dll"
        platform.startsWith("macos-") -> "lib$LIBRARY_BASE_NAME.dylib"
        else -> "lib$LIBRARY_BASE_NAME.so"
    }

    private fun unavailable(reason: String): State.Unavailable = State.Unavailable(reason).also { state = it }

    private sealed interface State {
        data object Uninitialised : State

        data class Ready(val version: String) : State

        data class Unavailable(val reason: String) : State
    }

    private external fun nativeVersion(): String

    private external fun decodeMp3Native(bytes: ByteArray): ByteArray?

    private external fun decodeFlacNative(bytes: ByteArray): ByteArray?
}
