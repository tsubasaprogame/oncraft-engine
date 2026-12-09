package org.oncraft.physics.jolt

import com.github.stephengold.joltjni.Jolt
import com.github.stephengold.joltjni.JoltPhysicsObject
import electrostatic4j.snaploader.LibraryInfo
import electrostatic4j.snaploader.LoadingCriterion
import electrostatic4j.snaploader.NativeBinaryLoader
import electrostatic4j.snaploader.filesystem.DirectoryPath
import electrostatic4j.snaploader.platform.NativeDynamicLibrary
import electrostatic4j.snaploader.platform.util.PlatformPredicate
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

/** Thrown when a world is constructed on a machine where the Jolt native runtime is unavailable. */
class JoltUnavailableException(message: String) : IllegalStateException(message)

/**
 * Process-wide Jolt runtime bootstrap.
 *
 * The native DLL is extracted once and loaded once per JVM. Jolt's factory, type registry,
 * allocator and callbacks are process-scoped: they are intentionally not torn down when an
 * individual [JoltPhysicsWorld] closes. The runtime starts Jolt's daemon cleaner thread, which
 * frees leaked native wrappers during GC and never keeps the JVM alive. This object never calls
 * `System.exit` and registers no non-daemon threads of its own.
 */
object JoltRuntime {
    const val JOLT_VERSION: String = "8.0.0"

    private val lock = Any()

    @Volatile
    private var state: State = State.Uninitialised

    /** Returns availability, attempting the one-time native load on first use. */
    fun availability(): JoltAvailability = ensureLoaded()

    /**
     * Idempotently loads and initialises Jolt. Subsequent calls return the cached result without
     * re-extracting or re-loading the DLL.
     */
    fun ensureLoaded(): JoltAvailability = when (val current = state) {
        is State.Ready -> current.availability
        is State.Unavailable -> current.availability
        State.Uninitialised -> synchronized(lock) {
            when (val loaded = state) {
                is State.Ready -> loaded.availability
                is State.Unavailable -> loaded.availability
                State.Uninitialised -> {
                    val next = load()
                    state = next
                    next.toAvailability()
                }
            }
        }
    }

    fun isLoaded(): Boolean = state is State.Ready

    fun version(): String? = (state as? State.Ready)?.availability?.version

    private fun load(): State {
        val platform = "${System.getProperty("os.name")}/${System.getProperty("os.arch")}"
        val unsupported = unsupportedReason()
        if (unsupported != null) {
            return State.Unavailable(JoltAvailability(false, unsupported, platform, null))
        }

        return try {
            val extraction = DirectoryPath(
                System.getProperty("java.io.tmpdir"),
                "oncraft-jolt",
                JOLT_VERSION,
            )
            Files.createDirectories(Path.of(extraction.path))

            val info = LibraryInfo(null, "joltjni", extraction)
            NativeBinaryLoader(info)
                .registerNativeLibraries(
                    arrayOf(
                        NativeDynamicLibrary(
                            "windows/x86-64/com/github/stephengold",
                            PlatformPredicate.WIN_X86_64,
                        ),
                    ),
                )
                .initPlatformLibrary()
                .setLoggingEnabled(false)
                .loadLibrary(LoadingCriterion.CLEAN_EXTRACTION)

            JoltPhysicsObject.startCleaner()
            Jolt.registerDefaultAllocator()
            Jolt.installDefaultAssertCallback()
            Jolt.installDefaultTraceCallback()

            // A second Jolt user in the same JVM may already own the factory. Reuse it instead of
            // failing: the factory and type registry are process-scoped by design.
            Jolt.newFactory()
            Jolt.registerTypes()

            val version = Jolt.versionString()
            State.Ready(JoltAvailability(true, null, platform, version))
        } catch (error: Throwable) {
            if (error is VirtualMachineError || error is ThreadDeath) {
                throw error
            }
            val detail = error.message?.takeIf { it.isNotBlank() } ?: error::class.java.name
            State.Unavailable(
                JoltAvailability(
                    available = false,
                    reason = "Failed to initialise Jolt native runtime: $detail",
                    platform = platform,
                    version = null,
                ),
            )
        }
    }

    private fun unsupportedReason(): String? {
        val os = System.getProperty("os.name").lowercase(Locale.ROOT)
        val arch = System.getProperty("os.arch").lowercase(Locale.ROOT)
        if (!os.contains("win")) {
            return "Jolt native library is bundled for Windows x86-64 only (os=$os, arch=$arch)"
        }
        if (arch !in X86_64_ARCHES) {
            return "Jolt native library is bundled for Windows x86-64 only (os=$os, arch=$arch)"
        }
        return null
    }

    private sealed interface State {
        fun toAvailability(): JoltAvailability

        data object Uninitialised : State {
            override fun toAvailability(): JoltAvailability =
                error("Jolt runtime is not initialised")
        }

        data class Ready(val availability: JoltAvailability) : State {
            override fun toAvailability(): JoltAvailability = availability
        }

        data class Unavailable(val availability: JoltAvailability) : State {
            override fun toAvailability(): JoltAvailability = availability
        }
    }

    private val X86_64_ARCHES = setOf("amd64", "x86_64", "x86-64")
}
