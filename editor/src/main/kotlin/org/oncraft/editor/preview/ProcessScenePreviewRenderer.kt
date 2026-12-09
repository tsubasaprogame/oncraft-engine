package org.oncraft.editor.preview

import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import org.oncraft.core.errors.Result
import org.oncraft.scene.model.SceneDocument
import org.oncraft.scene.model.SceneDocumentService

/** Factory for the preview process; injectable so unit tests never spawn a binary. */
fun interface PreviewProcessLauncher {
    fun launch(command: List<String>): Process
}

/**
 * Runs `oncraft-scene-preview` for one render request.
 *
 * Contract:
 * ```
 * oncraft-scene-preview --scene - --out <png> --width <u32> --height <u32> \
 *     --camera <x>,<y>,<z>,<yawDeg>,<pitchDeg>
 * ```
 * Canonical [SceneDocumentService.encode] JSON is written to stdin. The PNG is
 * decoded into a Compose [PreviewImage]; stderr and the exit code are surfaced as
 * a [PreviewException], never as an unhandled crash.
 *
 * Each call owns one temporary PNG (deleted in `finally`) and one process. The
 * method is blocking; callers must run it on `Dispatchers.IO`. [cancelActive]
 * kills the process in flight so a coalesced request cannot keep rendering.
 */
class ProcessScenePreviewRenderer(
    private val binaryPath: Path? = null,
    private val timeoutMillis: Long = DEFAULT_TIMEOUT_MILLIS,
    private val service: SceneDocumentService = SceneDocumentService(),
    private val launcher: PreviewProcessLauncher = PreviewProcessLauncher { command ->
        ProcessBuilder(command).start()
    },
    private val tempDirectory: Path? = null,
    private val decoder: (ByteArray) -> Result<PreviewImage> = PreviewImageDecoder::decode,
    private val resolveBinary: () -> Path? = { PreviewBinaryResolver.resolve(explicit = binaryPath) },
    private val describeBinary: () -> String = {
        PreviewBinaryResolver.describe(explicit = binaryPath)
    },
) : ScenePreviewRenderer {

    init {
        require(timeoutMillis > 0) { "timeoutMillis must be positive" }
    }

    private val active = AtomicReference<ActiveRender?>(null)

    override fun cancelActive() {
        active.get()?.cancel()
    }

    override fun render(
        document: SceneDocument,
        camera: PreviewCamera,
        width: Int,
        height: Int,
    ): Result<PreviewImage> {
        if (width <= 0 || height <= 0) {
            return failure(
                PreviewErrorKind.INVALID_REQUEST,
                "preview size must be positive, got ${width}x$height",
            )
        }

        val binary = resolveBinary()
        if (binary == null) {
            return failure(
                PreviewErrorKind.BINARY_MISSING,
                "oncraft-scene-preview binary not found (searched: ${describeBinary()})",
            )
        }
        if (!isRegularFile(binary)) {
            return failure(
                PreviewErrorKind.BINARY_MISSING,
                "oncraft-scene-preview binary not found: $binary",
            )
        }

        val jsonBytes = try {
            service.encode(document).toByteArray(StandardCharsets.UTF_8)
        } catch (error: Exception) {
            return Result.Failure(
                PreviewException(
                    PreviewErrorKind.ENCODE,
                    "scene document could not be encoded: ${error.message ?: error.javaClass.simpleName}",
                    error,
                ),
            )
        }

        val temp = try {
            Files.createTempFile(tempDirectory, TEMP_PREFIX, TEMP_SUFFIX)
        } catch (error: Exception) {
            return Result.Failure(
                PreviewException(
                    PreviewErrorKind.RENDER_IO,
                    "preview temp file could not be created: ${error.message ?: error.javaClass.simpleName}",
                    error,
                ),
            )
        }

        val command = listOf(
            binary.toString(),
            "--scene", "-",
            "--out", temp.toString(),
            "--width", width.toString(),
            "--height", height.toString(),
            "--camera", camera.cliArgument,
        )

        val render = ActiveRender(temp)
        active.getAndSet(render)?.cancel()

        var process: Process? = null
        try {
            val running = launcher.launch(command)
            process = running
            render.process = running
            if (render.cancelled) {
                running.destroyForcibly()
                return failure(PreviewErrorKind.CANCELLED, "preview render was cancelled")
            }

            val stderr = StringBuilder()
            val stderrReader = thread(isDaemon = true, name = "scene-preview-stderr") {
                readLimited(running.errorStream, stderr, STDERR_LIMIT)
            }
            // Diagnostics on stdout are discarded, but the pipe must be drained
            // or a chatty process can block forever.
            val stdoutDrain = thread(isDaemon = true, name = "scene-preview-stdout") {
                drain(running.inputStream)
            }
            val stdinWriter = thread(isDaemon = true, name = "scene-preview-stdin") {
                try {
                    running.outputStream.use { it.write(jsonBytes) }
                } catch (_: Exception) {
                    // The process exited or was killed; the exit result carries
                    // the useful information.
                }
            }

            val finished = try {
                running.waitFor(timeoutMillis, TimeUnit.MILLISECONDS)
            } catch (error: InterruptedException) {
                Thread.currentThread().interrupt()
                running.destroyForcibly()
                return failure(PreviewErrorKind.CANCELLED, "preview render was interrupted", error)
            }

            if (!finished) {
                running.destroyForcibly()
                running.waitFor(TERMINATE_JOIN_MILLIS, TimeUnit.MILLISECONDS)
                return failure(
                    PreviewErrorKind.TIMEOUT,
                    "scene preview timed out after ${timeoutMillis} ms",
                )
            }

            stdinWriter.join(IO_JOIN_MILLIS)
            stderrReader.join(IO_JOIN_MILLIS)
            stdoutDrain.join(IO_JOIN_MILLIS)

            if (render.cancelled || Thread.currentThread().isInterrupted) {
                return failure(PreviewErrorKind.CANCELLED, "preview render was cancelled")
            }

            val exit = try {
                running.exitValue()
            } catch (error: IllegalThreadStateException) {
                return failure(
                    PreviewErrorKind.RENDER_IO,
                    "scene preview process did not exit: ${error.message}",
                )
            }
            val stderrText = stderr.toString().trim()
            if (exit != 0) {
                return failure(exitKind(exit), exitMessage(exit, stderrText))
            }
            if (!isRegularFile(temp) || fileSize(temp) == 0L) {
                return failure(
                    PreviewErrorKind.RENDER_IO,
                    "scene preview exited successfully but wrote no PNG" +
                        stderrSuffix(stderrText),
                )
            }
            val bytes = try {
                Files.readAllBytes(temp)
            } catch (error: Exception) {
                return Result.Failure(
                    PreviewException(
                        PreviewErrorKind.RENDER_IO,
                        "preview PNG could not be read: ${error.message ?: error.javaClass.simpleName}",
                        error,
                    ),
                )
            }
            return decoder(bytes)
        } catch (error: Exception) {
            return Result.Failure(
                PreviewException(
                    PreviewErrorKind.RENDER_IO,
                    "scene preview process failed: ${error.message ?: error.javaClass.simpleName}",
                    error,
                ),
            )
        } finally {
            try {
                if (process?.isAlive == true) process.destroyForcibly()
            } catch (_: Exception) {
                // Best effort.
            }
            try {
                Files.deleteIfExists(temp)
            } catch (_: Exception) {
                // Best effort; a stale temp PNG is harmless.
            }
            active.compareAndSet(render, null)
        }
    }

    private class ActiveRender(val tempFile: Path) {
        @Volatile
        var process: Process? = null

        @Volatile
        var cancelled: Boolean = false

        fun cancel() {
            cancelled = true
            try {
                process?.destroyForcibly()
            } catch (_: Exception) {
                // Process already gone.
            }
        }
    }

    private fun failure(
        kind: PreviewErrorKind,
        message: String,
        cause: Throwable? = null,
    ): Result<PreviewImage> = Result.Failure(PreviewException(kind, message, cause))

    companion object {
        const val DEFAULT_TIMEOUT_MILLIS: Long = 30_000L
        const val STDERR_LIMIT: Int = 8 * 1024
        private const val TEMP_PREFIX = "oncraft-scene-preview-"
        private const val TEMP_SUFFIX = ".png"
        private const val IO_JOIN_MILLIS = 500L
        private const val TERMINATE_JOIN_MILLIS = 2_000L

        fun exitKind(exitCode: Int): PreviewErrorKind = when (exitCode) {
            2 -> PreviewErrorKind.USAGE
            3 -> PreviewErrorKind.SCENE
            4 -> PreviewErrorKind.RENDER_IO
            else -> PreviewErrorKind.PROCESS
        }

        fun exitMessage(exitCode: Int, stderr: String): String {
            val reason = when (exitCode) {
                2 -> "usage error"
                3 -> "scene error"
                4 -> "render/IO error"
                else -> "unexpected process failure"
            }
            return "scene preview failed (exit $exitCode, $reason)" + stderrSuffix(stderr)
        }

        private fun stderrSuffix(stderr: String): String =
            if (stderr.isBlank()) "" else ": ${stderr.lineSequence().joinToString(" | ")}"

        private fun isRegularFile(path: Path): Boolean =
            runCatching { Files.isRegularFile(path) }.getOrDefault(false)

        private fun fileSize(path: Path): Long =
            runCatching { Files.size(path) }.getOrDefault(0L)

        private fun readLimited(stream: InputStream, sink: StringBuilder, limit: Int) {
            try {
                val bytes = stream.readNBytes(limit)
                sink.append(String(bytes, StandardCharsets.UTF_8))
            } catch (_: Exception) {
                // The process was killed before it flushed stderr.
            }
        }

        private fun drain(stream: InputStream) {
            try {
                stream.use { it.readBytes() }
            } catch (_: Exception) {
                // Process killed; nothing to drain.
            }
        }
    }
}
