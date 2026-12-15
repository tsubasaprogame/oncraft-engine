package org.oncraft.editor.preview

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ArrayNode
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.ArrayDeque
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread
import kotlin.math.cos
import kotlin.math.sin
import org.oncraft.core.errors.Result
import org.oncraft.scene.model.SceneDocument
import org.oncraft.scene.model.SceneDocumentService
import org.oncraft.scene.model.SceneJson

/** Raised by a [PreviewSessionTransport] when no response arrived in time. */
class PreviewSessionTimeoutException : Exception("scene preview session response timed out")

/** Internal signal for a malformed binary/session framing sequence. */
private class PreviewSessionProtocolException(message: String) : Exception(message)

/**
 * Byte transport for the persistent preview protocol. Production uses a child
 * process; tests inject an in-memory implementation so no GPU is required.
 */
interface PreviewSessionTransport : AutoCloseable {
    /** Write exactly one request line and flush it. */
    fun writeLine(line: String)

    /**
     * Read the next complete response line.
     *
     * @return the line, or `null` on EOF.
     * @throws PreviewSessionTimeoutException when no line arrives within
     *   [timeoutMillis].
     */
    @Throws(PreviewSessionTimeoutException::class)
    fun readLine(timeoutMillis: Long): String?

    /**
     * Read exactly [count] raw bytes, used for protocol v2 RGBA8 frames.
     *
     * @return exactly [count] bytes, or `null` on EOF before all bytes arrived.
     * @throws PreviewSessionTimeoutException when the bytes do not arrive within
     *   [timeoutMillis].
     */
    @Throws(PreviewSessionTimeoutException::class)
    fun readBytes(count: Int, timeoutMillis: Long): ByteArray? =
        throw UnsupportedOperationException("session transport does not support raw frames")

    fun isAlive(): Boolean

    /** Collected stderr diagnostics, for failure messages. */
    fun diagnostics(): String = ""

    /** Force the child process (if any) to stop. */
    fun kill()
}

/** Starts one persistent preview process. */
fun interface PreviewSessionTransportFactory {
    fun start(binary: Path): PreviewSessionTransport
}

/**
 * Child-process transport. A daemon thread reads raw stdout bytes into a
 * chunked buffer so the renderer can apply deadlines to both JSON lines and
 * protocol v2 binary payloads without relying on blocking reads, and another
 * drains stderr so diagnostics never mix with the protocol stream.
 */
internal class ProcessPreviewSessionTransport(private val process: Process) : PreviewSessionTransport {

    private val stdin = BufferedWriter(OutputStreamWriter(process.outputStream, StandardCharsets.UTF_8))
    private val stdout: InputStream = process.inputStream
    private val stderrText = StringBuilder()

    private val lock = ReentrantLock()
    private val hasData = lock.newCondition()
    private val chunks = ArrayDeque<ByteArray>()
    private var headOffset = 0
    private var available = 0
    private var eof = false
    private val lineBuffer = ByteArrayOutputStream()

    private val stdoutReader = thread(isDaemon = true, name = "scene-preview-session-stdout") {
        val buffer = ByteArray(16 * 1024)
        try {
            while (true) {
                val read = stdout.read(buffer)
                if (read < 0) break
                if (read == 0) continue
                val copy = if (read == buffer.size) buffer.copyOf() else buffer.copyOf(read)
                lock.lock()
                try {
                    chunks.addLast(copy)
                    available += read
                    hasData.signalAll()
                } finally {
                    lock.unlock()
                }
            }
        } catch (_: Exception) {
            // Process killed or pipe closed; EOF is signalled below.
        } finally {
            lock.lock()
            try {
                eof = true
                hasData.signalAll()
            } finally {
                lock.unlock()
            }
        }
    }

    private val stderrReader = thread(isDaemon = true, name = "scene-preview-session-stderr") {
        try {
            BufferedReader(InputStreamReader(process.errorStream, StandardCharsets.UTF_8)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    synchronized(stderrText) {
                        if (stderrText.length < STDERR_LIMIT) stderrText.appendLine(line)
                    }
                    System.err.println(line)
                }
            }
        } catch (_: Exception) {
            // Process killed; nothing to drain.
        }
    }

    override fun writeLine(line: String) {
        synchronized(stdin) {
            stdin.write(line)
            stdin.newLine()
            stdin.flush()
        }
    }

    override fun readLine(timeoutMillis: Long): String? {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        lock.lock()
        try {
            while (true) {
                while (available > 0) {
                    val chunk = chunks.peekFirst() ?: break
                    val newlineIndex = findNewline(chunk, headOffset)
                    if (newlineIndex >= 0) {
                        val textBytes = newlineIndex - headOffset
                        if (textBytes > 0) {
                            lineBuffer.write(chunk, headOffset, textBytes)
                        }
                        val consumed = textBytes + 1
                        available -= consumed
                        headOffset = newlineIndex + 1
                        if (headOffset >= chunk.size) {
                            chunks.removeFirst()
                            headOffset = 0
                        }
                        return takeBufferedLine()
                    }
                    val remainingBytes = chunk.size - headOffset
                    if (remainingBytes > 0) {
                        lineBuffer.write(chunk, headOffset, remainingBytes)
                    }
                    available -= remainingBytes
                    chunks.removeFirst()
                    headOffset = 0
                }
                if (eof) {
                    return if (lineBuffer.size() > 0) takeBufferedLine() else null
                }
                val remainingNanos = deadline - System.nanoTime()
                if (remainingNanos <= 0L) throw PreviewSessionTimeoutException()
                try {
                    hasData.awaitNanos(remainingNanos)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw PreviewSessionTimeoutException()
                }
            }
        } finally {
            lock.unlock()
        }
    }

    override fun readBytes(count: Int, timeoutMillis: Long): ByteArray? {
        if (count == 0) return ByteArray(0)
        require(count > 0) { "count must not be negative" }
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        lock.lock()
        try {
            check(lineBuffer.size() == 0) { "cannot read raw bytes with a partial response line buffered" }
            val result = ByteArray(count)
            var offset = 0
            while (offset < count) {
                while (offset < count && available > 0) {
                    val chunk = chunks.peekFirst() ?: break
                    val take = minOf(count - offset, chunk.size - headOffset)
                    System.arraycopy(chunk, headOffset, result, offset, take)
                    offset += take
                    headOffset += take
                    available -= take
                    if (headOffset >= chunk.size) {
                        chunks.removeFirst()
                        headOffset = 0
                    }
                }
                if (offset == count) return result
                if (eof) return null
                val remainingNanos = deadline - System.nanoTime()
                if (remainingNanos <= 0L) throw PreviewSessionTimeoutException()
                try {
                    hasData.awaitNanos(remainingNanos)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw PreviewSessionTimeoutException()
                }
            }
            return result
        } finally {
            lock.unlock()
        }
    }

    private fun findNewline(chunk: ByteArray, start: Int): Int {
        var index = start
        while (index < chunk.size) {
            if (chunk[index] == NEWLINE) return index
            index += 1
        }
        return -1
    }

    private fun takeBufferedLine(): String {
        val bytes = lineBuffer.toByteArray()
        lineBuffer.reset()
        var length = bytes.size
        if (length > 0 && bytes[length - 1] == CARRIAGE_RETURN) length -= 1
        return String(bytes, 0, length, StandardCharsets.UTF_8)
    }

    override fun isAlive(): Boolean = process.isAlive

    override fun diagnostics(): String = synchronized(stderrText) { stderrText.toString() }

    override fun kill() {
        runCatching { process.destroyForcibly() }
    }

    override fun close() {
        runCatching { stdin.close() }
        runCatching { stdout.close() }
        kill()
        stdoutReader.join(CLOSE_JOIN_MILLIS)
        stderrReader.join(CLOSE_JOIN_MILLIS)
    }

    private companion object {
        const val STDERR_LIMIT = 8 * 1024
        const val CLOSE_JOIN_MILLIS = 2_000L
        const val NEWLINE: Byte = '\n'.code.toByte()
        const val CARRIAGE_RETURN: Byte = '\r'.code.toByte()
    }
}

/**
 * Persistent scene preview renderer.
 *
 * Starts `oncraft-scene-preview --session` once and keeps the child process and
 * its wgpu device alive across requests. Protocol v2 is preferred: camera-only
 * updates omit the scene payload, frames travel as raw top-down RGBA8 bytes
 * instead of base64 PNG, and cancellation is sent by revision. If the child
 * rejects v2 with `UNSUPPORTED_VERSION`, the renderer permanently falls back to
 * v1 (`inlinePng` with base64 PNG, then legacy `outputPath` for older binaries)
 * on the same process. If the session cannot start at all (for example an older
 * binary without `--session`), this renderer reports the reason through
 * [sessionDegradedReason] and delegates to the existing one-shot
 * [ProcessScenePreviewRenderer].
 */
class SessionScenePreviewRenderer(
    private val binaryPath: Path? = null,
    private val timeoutMillis: Long = ProcessScenePreviewRenderer.DEFAULT_TIMEOUT_MILLIS,
    private val service: SceneDocumentService = SceneDocumentService(),
    private val tempDirectory: Path? = null,
    private val maxInlinePngBytes: Int = MAX_INLINE_PNG_BYTES,
    private val decoder: (ByteArray) -> Result<PreviewImage> = PreviewImageDecoder::decode,
    private val rawDecoder: (Int, Int, ByteArray) -> Result<PreviewImage> = PreviewImageDecoder::decodeRgba,
    private val resolveBinary: () -> Path? = { PreviewBinaryResolver.resolve(explicit = binaryPath) },
    private val describeBinary: () -> String = {
        PreviewBinaryResolver.describe(explicit = binaryPath)
    },
    private val transportFactory: PreviewSessionTransportFactory = PreviewSessionTransportFactory { binary ->
        ProcessPreviewSessionTransport(
            ProcessBuilder(binary.toString(), SESSION_FLAG)
                .redirectErrorStream(false)
                .start(),
        )
    },
    private val fallbackFactory: () -> ScenePreviewRenderer = {
        ProcessScenePreviewRenderer(
            binaryPath = binaryPath,
            timeoutMillis = timeoutMillis,
            service = service,
            tempDirectory = tempDirectory,
            decoder = decoder,
            resolveBinary = resolveBinary,
            describeBinary = describeBinary,
        )
    },
) : ScenePreviewRenderer, AutoCloseable {

    init {
        require(timeoutMillis > 0) { "timeoutMillis must be positive" }
        require(maxInlinePngBytes > 0) { "maxInlinePngBytes must be positive" }
    }

    private enum class Outcome {
        RENDERED,
        STARTUP_FAILED,
        UNSUPPORTED_VERSION,
    }

    private enum class ProtocolMode {
        AUTO,
        V1,
    }

    private data class ActiveV2Request(
        val id: String,
        val revision: Long,
        val transport: PreviewSessionTransport,
    )

    private sealed interface V2Await {
        data class Message(val node: JsonNode, val payload: ByteArray?) : V2Await
        data object Eof : V2Await
    }

    private val lock = Any()
    private val nextId = AtomicLong(0)
    private val localRevision = AtomicLong(0)
    private val cancelled = AtomicBoolean(false)
    private val cancelSent = AtomicBoolean(false)
    private val activeV2 = AtomicReference<ActiveV2Request?>(null)
    private var transport: PreviewSessionTransport? = null
    private var fallbackRenderer: ScenePreviewRenderer? = null
    private var sessionServed = false
    private var lastSceneJson: String? = null
    private var sceneRevision: Long = 0L
    private var cachedSceneRevision: Long? = null

    @Volatile
    private var protocolMode = ProtocolMode.AUTO

    @Volatile
    private var closed = false

    /** Non-null once the persistent session has been permanently degraded. */
    @Volatile
    var sessionDegradedReason: String? = null
        private set

    /**
     * Non-null once the child rejected v2 and the renderer downgraded to the
     * v1 PNG session protocol.
     */
    @Volatile
    var v2FallbackReason: String? = null
        private set

    /**
     * Negotiated session protocol version: `2` after a raw RGBA8 frame, `1`
     * after a fallback to v1, or `null` before the first successful frame.
     */
    @Volatile
    var sessionProtocolVersion: Int? = null
        private set

    /**
     * Non-null once the child rejected `inlinePng` and the session was
     * downgraded to the legacy `outputPath` contract.
     */
    @Volatile
    var inlineUnsupportedReason: String? = null
        private set

    @Volatile
    private var inlineUnsupported = false

    override fun cancelActive() {
        cancelled.set(true)
        // A v2 cancel is a normal request line; write it without taking the
        // render lock (the render thread holds that lock while waiting).
        val active = activeV2.get() ?: return
        if (cancelSent.compareAndSet(false, true)) {
            val cancelLine = try {
                cancelRequestLine(active.revision)
            } catch (_: Exception) {
                null
            }
            if (cancelLine != null) {
                runCatching { active.transport.writeLine(cancelLine) }
            }
        }
    }

    override fun render(
        document: SceneDocument,
        camera: PreviewCamera,
        width: Int,
        height: Int,
    ): Result<PreviewImage> = renderWithRevision(
        document = document,
        camera = camera,
        width = width,
        height = height,
        revision = localRevision.incrementAndGet(),
    )

    override fun render(
        document: SceneDocument,
        camera: PreviewCamera,
        width: Int,
        height: Int,
        revision: Long,
    ): Result<PreviewImage> = renderWithRevision(
        document = document,
        camera = camera,
        width = width,
        height = height,
        revision = revision,
    )

    private fun renderWithRevision(
        document: SceneDocument,
        camera: PreviewCamera,
        width: Int,
        height: Int,
        revision: Long,
    ): Result<PreviewImage> {
        if (width <= 0 || height <= 0) {
            return failure(
                PreviewErrorKind.INVALID_REQUEST,
                "preview size must be positive, got ${width}x$height",
            )
        }
        if (closed) {
            return failure(PreviewErrorKind.PROCESS, "scene preview session is closed")
        }
        sessionDegradedReason?.let {
            return fallback().render(document, camera, width, height, revision)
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

        if (protocolMode != ProtocolMode.V1 && supportsV2(width, height)) {
            val v2Attempt = attemptV2(binary, document, camera, width, height, revision)
            if (v2Attempt.outcome == Outcome.STARTUP_FAILED) {
                degrade(v2Attempt.reason)
                return fallback().render(document, camera, width, height, revision)
            }
            if (v2Attempt.outcome == Outcome.RENDERED) {
                return v2Attempt.result
            }
            // UNSUPPORTED_VERSION: protocolMode is now V1, retry this render
            // through the legacy v1 PNG path on the same process.
        }
        return renderV1(binary, document, camera, width, height, revision)
    }

    private fun renderV1(
        binary: Path,
        document: SceneDocument,
        camera: PreviewCamera,
        width: Int,
        height: Int,
        revision: Long,
    ): Result<PreviewImage> {
        val useInline = !inlineUnsupported &&
            width <= MAX_INLINE_DIMENSION &&
            height <= MAX_INLINE_DIMENSION
        if (useInline) {
            val inlineAttempt = attempt(binary, document, camera, width, height, inline = true)
            if (inlineAttempt.outcome == Outcome.STARTUP_FAILED) {
                degrade(inlineAttempt.reason)
                return fallback().render(document, camera, width, height, revision)
            }
            val inline = inlineAttempt.result
            if (inline.isSuccess() || !isInlineContractRejection(inline)) return inline

            // An older child ignores `inlinePng`, then rejects the missing
            // `outputPath`. Retry once through the legacy contract. Only a
            // successful retry proves the binary lacks inline support; if the
            // file-mode request fails too, the inline error was genuine.
            val retry = attempt(binary, document, camera, width, height, inline = false)
            if (retry.outcome == Outcome.STARTUP_FAILED) {
                degrade(retry.reason)
                return fallback().render(document, camera, width, height, revision)
            }
            if (retry.result.isSuccess()) {
                markInlineUnsupported()
                return retry.result
            }
            return inline
        }

        val fileAttempt = attempt(binary, document, camera, width, height, inline = false)
        if (fileAttempt.outcome == Outcome.STARTUP_FAILED) {
            degrade(fileAttempt.reason)
            return fallback().render(document, camera, width, height, revision)
        }
        return fileAttempt.result
    }

    private fun supportsV2(width: Int, height: Int): Boolean {
        if (width > MAX_SESSION_DIMENSION || height > MAX_SESSION_DIMENSION) return false
        val bytes = width.toLong() * height.toLong() * 4L
        return bytes <= MAX_RAW_FRAME_BYTES.toLong()
    }

    /**
     * One request/response round-trip. Inline attempts never create a file;
     * file-mode attempts own one temporary PNG that is deleted before returning.
     */
    private fun attempt(
        binary: Path,
        document: SceneDocument,
        camera: PreviewCamera,
        width: Int,
        height: Int,
        inline: Boolean,
    ): Attempt {
        val temp = if (inline) {
            null
        } else {
            try {
                if (tempDirectory != null) {
                    Files.createTempFile(tempDirectory, TEMP_PREFIX, TEMP_SUFFIX)
                } else {
                    Files.createTempFile(TEMP_PREFIX, TEMP_SUFFIX)
                }
            } catch (error: Exception) {
                return Attempt(
                    outcome = Outcome.RENDERED,
                    result = Result.Failure(
                        PreviewException(
                            PreviewErrorKind.RENDER_IO,
                            "preview temp file could not be created: ${error.message ?: error.javaClass.simpleName}",
                            error,
                        ),
                    ),
                )
            }
        }

        try {
            return synchronized(lock) {
                if (closed) {
                    Attempt(
                        outcome = Outcome.RENDERED,
                        result = failure(PreviewErrorKind.PROCESS, "scene preview session is closed"),
                    )
                } else {
                    runSession(binary, document, camera, width, height, temp, inline)
                }
            }
        } finally {
            if (temp != null) runCatching { Files.deleteIfExists(temp) }
        }
    }

    private fun attemptV2(
        binary: Path,
        document: SceneDocument,
        camera: PreviewCamera,
        width: Int,
        height: Int,
        revision: Long,
    ): Attempt = synchronized(lock) {
        if (closed) {
            Attempt(
                outcome = Outcome.RENDERED,
                result = failure(PreviewErrorKind.PROCESS, "scene preview session is closed"),
            )
        } else {
            runV2Session(binary, document, camera, width, height, revision)
        }
    }

    private fun isInlineContractRejection(result: Result<PreviewImage>): Boolean =
        ((result as? Result.Failure)?.error as? PreviewException)?.kind ==
            PreviewErrorKind.INVALID_REQUEST

    private fun markInlineUnsupported() {
        if (inlineUnsupportedReason == null) {
            inlineUnsupportedReason =
                "scene preview session rejected inlinePng; using the outputPath fallback"
            System.err.println("oncraft-editor: $inlineUnsupportedReason")
        }
        inlineUnsupported = true
    }

    private fun markV2Unsupported(message: String) {
        cachedSceneRevision = null
        if (v2FallbackReason == null) {
            v2FallbackReason =
                "scene preview session rejected protocol v2: $message; using v1 PNG fallback"
            System.err.println("oncraft-editor: $v2FallbackReason")
        }
        protocolMode = ProtocolMode.V1
        sessionProtocolVersion = 1
    }

    override fun close() {
        closed = true
        cancelled.set(true)
        synchronized(lock) {
            activeV2.set(null)
            resetTransport()
            val fallback = fallbackRenderer
            fallbackRenderer = null
            if (fallback is AutoCloseable) {
                runCatching { fallback.close() }
            }
        }
    }

    private data class Attempt(
        val outcome: Outcome,
        val result: Result<PreviewImage>,
        val reason: String = "",
    )

    private fun runV2Session(
        binary: Path,
        document: SceneDocument,
        camera: PreviewCamera,
        width: Int,
        height: Int,
        requestRevision: Long,
    ): Attempt {
        val sceneJson = try {
            service.encode(document)
        } catch (error: Exception) {
            return Attempt(
                outcome = Outcome.RENDERED,
                result = Result.Failure(
                    PreviewException(
                        PreviewErrorKind.ENCODE,
                        "scene document could not be encoded: ${error.message ?: error.javaClass.simpleName}",
                        error,
                    ),
                ),
            )
        }

        if (lastSceneJson != sceneJson) {
            lastSceneJson = sceneJson
            sceneRevision = if (sceneRevision == Long.MAX_VALUE) Long.MAX_VALUE else sceneRevision + 1
        }
        val currentSceneRevision = sceneRevision

        val session = try {
            ensureTransport(binary)
        } catch (error: Exception) {
            resetTransport()
            return Attempt(
                outcome = Outcome.STARTUP_FAILED,
                result = failure(PreviewErrorKind.PROCESS, "session startup failed"),
                reason = "cannot start '$binary --session': ${error.message ?: error.javaClass.simpleName}",
            )
        }
        // Resolve after ensureTransport(): a restarted transport has no cached
        // scene plan, so the request must resend the scene.
        val includeScene = cachedSceneRevision != currentSceneRevision

        val id = "preview-${nextId.incrementAndGet()}"
        val request = try {
            v2RequestLine(
                id = id,
                sceneJson = sceneJson,
                includeScene = includeScene,
                camera = camera,
                width = width,
                height = height,
                sceneRevision = currentSceneRevision,
                requestRevision = requestRevision,
            )
        } catch (error: Exception) {
            return Attempt(
                outcome = Outcome.RENDERED,
                result = Result.Failure(
                    PreviewException(
                        PreviewErrorKind.ENCODE,
                        "scene document could not be encoded: ${error.message ?: error.javaClass.simpleName}",
                        error,
                    ),
                ),
            )
        }

        cancelled.set(false)
        cancelSent.set(false)
        try {
            session.writeLine(request)
        } catch (error: Exception) {
            val reason = "scene preview session write failed: ${error.message ?: error.javaClass.simpleName}"
            resetTransport()
            return if (!sessionServed) {
                Attempt(
                    outcome = Outcome.STARTUP_FAILED,
                    result = failure(PreviewErrorKind.PROCESS, reason),
                    reason = reason,
                )
            } else {
                Attempt(
                    outcome = Outcome.RENDERED,
                    result = failure(PreviewErrorKind.PROCESS, reason),
                )
            }
        }

        val active = ActiveV2Request(id, requestRevision, session)
        activeV2.set(active)
        try {
            if (cancelled.get()) {
                if (cancelSent.compareAndSet(false, true)) {
                    runCatching { session.writeLine(cancelRequestLine(requestRevision)) }
                }
            }

            val awaited = try {
                awaitV2Response(session, id)
            } catch (_: PreviewSessionTimeoutException) {
                val diagnostics = diagnosticsSuffix(session)
                session.kill()
                resetTransport()
                return Attempt(
                    outcome = Outcome.RENDERED,
                    result = failure(
                        PreviewErrorKind.TIMEOUT,
                        "scene preview session timed out after $timeoutMillis ms$diagnostics",
                    ),
                )
            } catch (error: PreviewSessionProtocolException) {
                resetTransport()
                return Attempt(
                    outcome = Outcome.RENDERED,
                    result = failure(
                        PreviewErrorKind.PROCESS,
                        "scene preview session protocol error: ${error.message ?: "malformed response"}",
                        error,
                    ),
                )
            } catch (error: Exception) {
                val reason = "scene preview session read failed: ${error.message ?: error.javaClass.simpleName}"
                resetTransport()
                return if (!sessionServed) {
                    Attempt(
                        outcome = Outcome.STARTUP_FAILED,
                        result = failure(PreviewErrorKind.PROCESS, reason),
                        reason = reason,
                    )
                } else {
                    Attempt(
                        outcome = Outcome.RENDERED,
                        result = failure(PreviewErrorKind.PROCESS, reason),
                    )
                }
            }

            if (awaited is V2Await.Eof) {
                val reason = "scene preview session ended before responding" + diagnosticsSuffix(session)
                resetTransport()
                return if (!sessionServed) {
                    Attempt(
                        outcome = Outcome.STARTUP_FAILED,
                        result = failure(PreviewErrorKind.PROCESS, reason),
                        reason = "$reason (is this binary built with --session?)",
                    )
                } else {
                    Attempt(
                        outcome = Outcome.RENDERED,
                        result = failure(PreviewErrorKind.PROCESS, reason),
                    )
                }
            }

            sessionServed = true
            val message = awaited as V2Await.Message
            val node = message.node
            val version = node.path("version").asInt(-1)
            val ok = node.path("ok").asBoolean(false)
            if (!ok) {
                val code = node.path("error").path("code").asText("")
                val errorMessage =
                    node.path("error").path("message").asText("preview session reported an error")
                if (code == CODE_UNSUPPORTED_VERSION) {
                    markV2Unsupported(errorMessage)
                    return Attempt(
                        outcome = Outcome.UNSUPPORTED_VERSION,
                        result = failure(PreviewErrorKind.USAGE, errorMessage),
                    )
                }
                if (cancelled.get()) {
                    return Attempt(
                        outcome = Outcome.RENDERED,
                        result = failure(PreviewErrorKind.CANCELLED, "preview render was cancelled"),
                    )
                }
                if (version != PROTOCOL_VERSION_V2) {
                    return Attempt(
                        outcome = Outcome.RENDERED,
                        result = failure(
                            PreviewErrorKind.PROCESS,
                            "unsupported preview session protocol version $version (expected $PROTOCOL_VERSION_V2)",
                        ),
                    )
                }
                val detail = if (code.isBlank()) errorMessage else "$errorMessage (code: $code)"
                return Attempt(
                    outcome = Outcome.RENDERED,
                    result = failure(errorKind(code), detail),
                )
            }

            if (cancelled.get()) {
                return Attempt(
                    outcome = Outcome.RENDERED,
                    result = failure(PreviewErrorKind.CANCELLED, "preview render was cancelled"),
                )
            }
            if (version != PROTOCOL_VERSION_V2) {
                return Attempt(
                    outcome = Outcome.RENDERED,
                    result = failure(
                        PreviewErrorKind.PROCESS,
                        "unsupported preview session protocol version $version (expected $PROTOCOL_VERSION_V2)",
                    ),
                )
            }
            val payload = message.payload ?: ByteArray(0)
            val result = v2FrameToResult(
                node = node,
                payload = payload,
                requestedWidth = width,
                requestedHeight = height,
                expectedSceneRevision = currentSceneRevision,
                expectedRequestRevision = requestRevision,
            )
            if (result.isSuccess()) {
                cachedSceneRevision = currentSceneRevision
                sessionProtocolVersion = PROTOCOL_VERSION_V2
            }
            return Attempt(
                outcome = Outcome.RENDERED,
                result = result,
            )
        } finally {
            activeV2.compareAndSet(active, null)
        }
    }

    private fun runSession(
        binary: Path,
        document: SceneDocument,
        camera: PreviewCamera,
        width: Int,
        height: Int,
        output: Path?,
        inline: Boolean,
    ): Attempt {
        // A v1 request may rebuild the child's cached plan without a v2
        // revision; force the next v2 request to include the scene payload.
        cachedSceneRevision = null
        val session = try {
            ensureTransport(binary)
        } catch (error: Exception) {
            resetTransport()
            return Attempt(
                outcome = Outcome.STARTUP_FAILED,
                result = failure(PreviewErrorKind.PROCESS, "session startup failed"),
                reason = "cannot start '$binary --session': ${error.message ?: error.javaClass.simpleName}",
            )
        }

        val id = "preview-${nextId.incrementAndGet()}"
        val request = try {
            requestLine(id, document, camera, width, height, output, inline)
        } catch (error: Exception) {
            return Attempt(
                outcome = Outcome.RENDERED,
                result = Result.Failure(
                    PreviewException(
                        PreviewErrorKind.ENCODE,
                        "scene document could not be encoded: ${error.message ?: error.javaClass.simpleName}",
                        error,
                    ),
                ),
            )
        }

        cancelled.set(false)
        try {
            session.writeLine(request)
        } catch (error: Exception) {
            val reason = "scene preview session write failed: ${error.message ?: error.javaClass.simpleName}"
            resetTransport()
            return if (!sessionServed) {
                Attempt(
                    outcome = Outcome.STARTUP_FAILED,
                    result = failure(PreviewErrorKind.PROCESS, reason),
                    reason = reason,
                )
            } else {
                Attempt(
                    outcome = Outcome.RENDERED,
                    result = failure(PreviewErrorKind.PROCESS, reason),
                )
            }
        }

        val response = try {
            awaitResponse(session, id)
        } catch (_: PreviewSessionTimeoutException) {
            val diagnostics = diagnosticsSuffix(session)
            session.kill()
            resetTransport()
            return Attempt(
                outcome = Outcome.RENDERED,
                result = failure(
                    PreviewErrorKind.TIMEOUT,
                    "scene preview session timed out after $timeoutMillis ms$diagnostics",
                ),
            )
        }
        if (response == null) {
            val reason = "scene preview session ended before responding" + diagnosticsSuffix(session)
            resetTransport()
            return if (!sessionServed) {
                Attempt(
                    outcome = Outcome.STARTUP_FAILED,
                    result = failure(PreviewErrorKind.PROCESS, reason),
                    reason = "$reason (is this binary built with --session?)",
                )
            } else {
                Attempt(
                    outcome = Outcome.RENDERED,
                    result = failure(PreviewErrorKind.PROCESS, reason),
                )
            }
        }
        sessionServed = true

        if (cancelled.get()) {
            return Attempt(
                outcome = Outcome.RENDERED,
                result = failure(PreviewErrorKind.CANCELLED, "preview render was cancelled"),
            )
        }
        return Attempt(
            outcome = Outcome.RENDERED,
            result = responseToResult(response),
        )
    }

    private fun ensureTransport(binary: Path): PreviewSessionTransport {
        val existing = transport
        if (existing != null && existing.isAlive()) return existing
        resetTransport()
        val started = transportFactory.start(binary)
        transport = started
        cachedSceneRevision = null
        return started
    }

    private fun resetTransport() {
        val current = transport
        transport = null
        cachedSceneRevision = null
        runCatching { current?.close() }
    }

    private fun degrade(reason: String) {
        synchronized(lock) {
            if (sessionDegradedReason == null) {
                sessionDegradedReason =
                    "persistent preview session unavailable: $reason; using one-shot preview"
                System.err.println("oncraft-editor: $sessionDegradedReason")
            }
            resetTransport()
        }
    }

    private fun fallback(): ScenePreviewRenderer = synchronized(lock) {
        fallbackRenderer ?: fallbackFactory().also { fallbackRenderer = it }
    }

    private fun awaitResponse(session: PreviewSessionTransport, id: String): JsonNode? {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (true) {
            val remainingMillis = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
            if (remainingMillis <= 0) throw PreviewSessionTimeoutException()
            val slice = minOf(remainingMillis, CANCEL_POLL_MILLIS)
            val line = try {
                session.readLine(slice)
            } catch (_: PreviewSessionTimeoutException) {
                continue
            } ?: return null
            val node = runCatching { protocolMapper.readTree(line) }.getOrNull() ?: continue
            if (!node.isObject) continue
            if (node.path("id").asText("") == id) return node
            // A late response to a cancelled request: skip it and keep waiting
            // for the id that belongs to this render.
        }
    }

    private fun awaitV2Response(session: PreviewSessionTransport, id: String): V2Await {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (true) {
            val remainingMillis = remainingMillis(deadline)
            val slice = minOf(remainingMillis, CANCEL_POLL_MILLIS)
            val line = try {
                session.readLine(slice)
            } catch (_: PreviewSessionTimeoutException) {
                continue
            } ?: return V2Await.Eof
            val node = runCatching { protocolMapper.readTree(line) }.getOrNull() ?: continue
            if (!node.isObject) continue
            if (node.path("type").asText("") == CANCEL_ACK_TYPE) continue

            val responseId = node.path("id").asText("")
            val ok = node.path("ok").asBoolean(false)
            val version = node.path("version").asInt(-1)
            if (responseId != id) {
                val code = node.path("error").path("code").asText("")
                if (!ok && code == CODE_UNSUPPORTED_VERSION && responseId.isBlank()) {
                    return V2Await.Message(node, null)
                }
                // A stale v2 success frame is followed by its raw payload;
                // consume it so the stream stays framed for the next line.
                if (ok && version == PROTOCOL_VERSION_V2) {
                    val staleLength = rawPayloadLengthOrThrow(node)
                    if (staleLength > 0) {
                        val stalePayload = readExactBytes(session, staleLength, deadline)
                            ?: return V2Await.Eof
                        if (stalePayload.size != staleLength) {
                            throw PreviewSessionProtocolException(
                                "truncated stale preview frame: expected $staleLength bytes, got ${stalePayload.size}",
                            )
                        }
                    }
                }
                continue
            }

            if (ok && version == PROTOCOL_VERSION_V2) {
                val length = rawPayloadLengthOrThrow(node)
                val payload = if (length == 0) {
                    ByteArray(0)
                } else {
                    readExactBytes(session, length, deadline) ?: return V2Await.Eof
                }
                if (payload.size != length) {
                    throw PreviewSessionProtocolException(
                        "truncated preview frame: expected $length bytes, got ${payload.size}",
                    )
                }
                return V2Await.Message(node, payload)
            }
            return V2Await.Message(node, null)
        }
    }

    private fun remainingMillis(deadline: Long): Long {
        val remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
        if (remaining <= 0) throw PreviewSessionTimeoutException()
        return remaining
    }

    private fun rawPayloadLengthOrThrow(node: JsonNode): Int {
        val lengthNode = node.path("byteLength")
        if (!lengthNode.isIntegralNumber) {
            throw PreviewSessionProtocolException("preview session v2 frame has no integer byteLength")
        }
        val length = lengthNode.asLong(-1L)
        if (length < 0L || length > MAX_RAW_FRAME_BYTES.toLong() || length > Int.MAX_VALUE) {
            throw PreviewSessionProtocolException(
                "preview session v2 frame byteLength $length is outside the $MAX_RAW_FRAME_BYTES byte limit",
            )
        }
        return length.toInt()
    }

    private fun readExactBytes(
        session: PreviewSessionTransport,
        count: Int,
        deadline: Long,
    ): ByteArray? {
        val remaining = remainingMillis(deadline)
        return session.readBytes(count, remaining)
    }

    private fun v2FrameToResult(
        node: JsonNode,
        payload: ByteArray,
        requestedWidth: Int,
        requestedHeight: Int,
        expectedSceneRevision: Long,
        expectedRequestRevision: Long,
    ): Result<PreviewImage> {
        val format = node.path("format").asText("")
        if (format != RAW_RGBA8_FORMAT) {
            return failure(
                PreviewErrorKind.PROCESS,
                "preview session v2 response has unsupported format '$format' (expected $RAW_RGBA8_FORMAT)",
            )
        }
        val responseWidth = node.path("width").asInt(-1)
        val responseHeight = node.path("height").asInt(-1)
        if (responseWidth != requestedWidth || responseHeight != requestedHeight) {
            return failure(
                PreviewErrorKind.PROCESS,
                "preview session v2 response dimensions ${responseWidth}x$responseHeight " +
                    "do not match requested ${requestedWidth}x$requestedHeight",
            )
        }
        val reportedSceneRevision = node.path("sceneRevision").asLong(-1L)
        if (reportedSceneRevision != expectedSceneRevision) {
            return failure(
                PreviewErrorKind.PROCESS,
                "preview session v2 response sceneRevision $reportedSceneRevision " +
                    "does not match requested $expectedSceneRevision",
            )
        }
        val reportedRequestRevision = node.path("requestRevision").asLong(-1L)
        if (reportedRequestRevision != expectedRequestRevision) {
            return failure(
                PreviewErrorKind.PROCESS,
                "preview session v2 response requestRevision $reportedRequestRevision " +
                    "does not match requested $expectedRequestRevision",
            )
        }
        val expectedBytes = responseWidth.toLong() * responseHeight.toLong() * 4L
        val byteLength = node.path("byteLength").asLong(-1L)
        if (expectedBytes > MAX_RAW_FRAME_BYTES.toLong() || byteLength != expectedBytes) {
            return failure(
                PreviewErrorKind.PROCESS,
                "preview session v2 byteLength $byteLength does not match " +
                    "${responseWidth}x$responseHeight RGBA8 ($expectedBytes bytes)",
            )
        }
        if (payload.size.toLong() != expectedBytes) {
            return failure(
                PreviewErrorKind.PROCESS,
                "preview session v2 frame carried ${payload.size} bytes, expected $expectedBytes",
            )
        }
        if (payload.size > MAX_RAW_FRAME_BYTES) {
            return failure(
                PreviewErrorKind.INVALID_REQUEST,
                "preview session v2 frame is ${payload.size} bytes, exceeding the " +
                    "$MAX_RAW_FRAME_BYTES byte raw frame limit",
            )
        }
        val expectedSha = node.path("sha256").asText("")
        if (expectedSha.isBlank()) {
            return failure(PreviewErrorKind.PROCESS, "preview session v2 response has no sha256")
        }
        val actualSha = sha256Hex(payload)
        if (!actualSha.equals(expectedSha, ignoreCase = true)) {
            return failure(
                PreviewErrorKind.RENDER_IO,
                "preview raw frame checksum mismatch: expected $expectedSha, got $actualSha",
            )
        }
        return try {
            rawDecoder(responseWidth, responseHeight, payload)
        } catch (error: Exception) {
            Result.Failure(
                PreviewException(
                    PreviewErrorKind.DECODE,
                    "preview raw frame could not be decoded: ${error.message ?: error.javaClass.simpleName}",
                    error,
                ),
            )
        }
    }

    private fun responseToResult(node: JsonNode): Result<PreviewImage> {
        val version = node.path("version").asInt(-1)
        if (version != PROTOCOL_VERSION) {
            return failure(
                PreviewErrorKind.PROCESS,
                "unsupported preview session protocol version $version (expected $PROTOCOL_VERSION)",
            )
        }
        if (!node.path("ok").asBoolean(false)) {
            val code = node.path("error").path("code").asText("")
            val message = node.path("error").path("message").asText("preview session reported an error")
            val detail = if (code.isBlank()) message else "$message (code: $code)"
            return failure(errorKind(code), detail)
        }

        val expectedSha = node.path("sha256").asText("")
        if (expectedSha.isBlank()) {
            return failure(PreviewErrorKind.PROCESS, "preview session response has no sha256")
        }
        val responseWidth = node.path("width").asInt(-1)
        val responseHeight = node.path("height").asInt(-1)
        if (responseWidth <= 0 || responseHeight <= 0) {
            return failure(PreviewErrorKind.PROCESS, "preview session response has invalid dimensions")
        }

        val pngBase64 = node.path("pngBase64").asText("")
        if (node.path("inlinePng").asBoolean(false) || pngBase64.isNotEmpty()) {
            return inlineResponseToResult(pngBase64, expectedSha)
        }

        // Legacy outputPath responses (older binaries) stay supported.
        val outputPath = node.path("outputPath").asText("")
        if (outputPath.isBlank()) {
            return failure(
                PreviewErrorKind.PROCESS,
                "preview session response has neither pngBase64 nor outputPath",
            )
        }
        val bytes = try {
            Files.readAllBytes(Path.of(outputPath))
        } catch (error: Exception) {
            return Result.Failure(
                PreviewException(
                    PreviewErrorKind.RENDER_IO,
                    "preview PNG could not be read: ${error.message ?: error.javaClass.simpleName}",
                    error,
                ),
            )
        }
        return verifyAndDecode(bytes, expectedSha)
    }

    private fun inlineResponseToResult(
        pngBase64: String,
        expectedSha: String,
    ): Result<PreviewImage> {
        if (pngBase64.isEmpty()) {
            return failure(
                PreviewErrorKind.PROCESS,
                "preview session inline response has no pngBase64",
            )
        }
        val maxEncodedChars = (maxInlinePngBytes + 2) / 3 * 4
        if (pngBase64.length > maxEncodedChars) {
            return failure(
                PreviewErrorKind.INVALID_REQUEST,
                "preview session pngBase64 is ${pngBase64.length} chars, exceeding the " +
                    "$maxInlinePngBytes byte inline limit",
            )
        }
        val bytes = try {
            Base64.getDecoder().decode(pngBase64)
        } catch (error: IllegalArgumentException) {
            return failure(
                PreviewErrorKind.DECODE,
                "preview session pngBase64 is not valid base64: " +
                    (error.message ?: error.javaClass.simpleName),
                error,
            )
        }
        if (bytes.size > maxInlinePngBytes) {
            return failure(
                PreviewErrorKind.INVALID_REQUEST,
                "preview session returned ${bytes.size} PNG bytes, exceeding the " +
                    "$maxInlinePngBytes byte inline limit",
            )
        }
        return verifyAndDecode(bytes, expectedSha)
    }

    private fun verifyAndDecode(bytes: ByteArray, expectedSha: String): Result<PreviewImage> {
        val actualSha = sha256Hex(bytes)
        if (!actualSha.equals(expectedSha, ignoreCase = true)) {
            return failure(
                PreviewErrorKind.RENDER_IO,
                "preview PNG checksum mismatch: expected $expectedSha, got $actualSha",
            )
        }
        return decoder(bytes)
    }

    private fun v2RequestLine(
        id: String,
        sceneJson: String,
        includeScene: Boolean,
        camera: PreviewCamera,
        width: Int,
        height: Int,
        sceneRevision: Long,
        requestRevision: Long,
    ): String {
        val root = protocolMapper.createObjectNode()
        root.put("version", PROTOCOL_VERSION_V2)
        root.put("id", id)
        if (includeScene) {
            val sceneNode = SceneJson.mapper.readTree(sceneJson)
                ?: error("scene document encoded to an empty JSON tree")
            root.set<JsonNode>("scene", sceneNode)
        }
        root.put("sceneRevision", sceneRevision)
        root.put("revision", requestRevision)
        putCamera(root, camera)
        root.put("width", width)
        root.put("height", height)
        return protocolMapper.writeValueAsString(root)
    }

    private fun cancelRequestLine(revision: Long): String {
        val root = protocolMapper.createObjectNode()
        root.put("version", PROTOCOL_VERSION_V2)
        root.put("type", "cancel")
        root.put("revision", revision)
        return protocolMapper.writeValueAsString(root)
    }

    private fun requestLine(
        id: String,
        document: SceneDocument,
        camera: PreviewCamera,
        width: Int,
        height: Int,
        output: Path?,
        inline: Boolean,
    ): String {
        val sceneJson = service.encode(document)
        val sceneNode = SceneJson.mapper.readTree(sceneJson)
            ?: error("scene document encoded to an empty JSON tree")
        val root = protocolMapper.createObjectNode()
        root.put("version", PROTOCOL_VERSION)
        root.put("id", id)
        root.set<JsonNode>("scene", sceneNode)
        putCamera(root, camera)

        if (inline) {
            root.put("inlinePng", true)
        } else {
            root.put("outputPath", requireNotNull(output) { "file mode requires an output path" }.toString())
        }
        root.put("width", width)
        root.put("height", height)
        return protocolMapper.writeValueAsString(root)
    }

    private fun putCamera(root: com.fasterxml.jackson.databind.node.ObjectNode, camera: PreviewCamera) {
        val clamped = camera.clamp
        val eye = orbitEye(clamped)
        val cameraNode = root.putObject("camera")
        cameraNode.set<ArrayNode>(
            "position",
            protocolMapper.createArrayNode().add(eye.x).add(eye.y).add(eye.z),
        )
        cameraNode.set<ArrayNode>(
            "target",
            protocolMapper.createArrayNode()
                .add(clamped.target.x)
                .add(clamped.target.y)
                .add(clamped.target.z),
        )
        cameraNode.put("fovY", DEFAULT_FOV_Y_DEGREES)
    }

    private data class OrbitEye(val x: Double, val y: Double, val z: Double)

    private fun orbitEye(camera: PreviewCamera): OrbitEye {
        val yaw = Math.toRadians(camera.yawDeg.toDouble())
        val pitch = Math.toRadians(camera.pitchDeg.toDouble())
        val forwardX = cos(pitch) * sin(yaw)
        val forwardY = sin(pitch)
        val forwardZ = -cos(pitch) * cos(yaw)
        return OrbitEye(
            x = camera.target.x - forwardX * camera.distance,
            y = camera.target.y - forwardY * camera.distance,
            z = camera.target.z - forwardZ * camera.distance,
        )
    }

    private fun failure(
        kind: PreviewErrorKind,
        message: String,
        cause: Throwable? = null,
    ): Result<PreviewImage> = Result.Failure(PreviewException(kind, message, cause))

    private fun errorKind(code: String): PreviewErrorKind = when (code) {
        "UNSUPPORTED_VERSION" -> PreviewErrorKind.USAGE
        "INVALID_JSON", "INVALID_REQUEST" -> PreviewErrorKind.INVALID_REQUEST
        "SCENE_ERROR" -> PreviewErrorKind.SCENE
        "RENDER_ERROR", "OUTPUT_ERROR" -> PreviewErrorKind.RENDER_IO
        "CANCELLED" -> PreviewErrorKind.CANCELLED
        else -> PreviewErrorKind.PROCESS
    }

    private fun diagnosticsSuffix(session: PreviewSessionTransport): String {
        val text = session.diagnostics().trim()
        return if (text.isEmpty()) "" else ": ${text.lineSequence().joinToString(" | ")}"
    }

    private fun isRegularFile(path: Path): Boolean =
        runCatching { Files.isRegularFile(path) }.getOrDefault(false)

    private companion object {
        const val SESSION_FLAG = "--session"
        const val PROTOCOL_VERSION = 1
        const val PROTOCOL_VERSION_V2 = 2
        const val CANCEL_ACK_TYPE = "cancelAck"
        const val CODE_UNSUPPORTED_VERSION = "UNSUPPORTED_VERSION"
        const val RAW_RGBA8_FORMAT = "rawRgba8"
        /** Mirrors `MAX_INLINE_PNG_BYTES` in the Rust session protocol. */
        const val MAX_INLINE_PNG_BYTES: Int = 32 * 1024 * 1024

        /** Mirrors `MAX_INLINE_DIMENSION`; larger frames use `outputPath`. */
        const val MAX_INLINE_DIMENSION: Int = 4_096
        /** Mirrors `MAX_SESSION_DIMENSION` / `MAX_RAW_FRAME_BYTES` in v2. */
        const val MAX_SESSION_DIMENSION: Int = 4_096
        const val MAX_RAW_FRAME_BYTES: Int = 64 * 1024 * 1024
        const val DEFAULT_FOV_Y_DEGREES = 60.0
        const val CANCEL_POLL_MILLIS = 100L
        const val TEMP_PREFIX = "oncraft-scene-preview-session-"
        const val TEMP_SUFFIX = ".png"
        val protocolMapper = ObjectMapper()

        fun sha256Hex(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256")
                .digest(bytes)
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
}
