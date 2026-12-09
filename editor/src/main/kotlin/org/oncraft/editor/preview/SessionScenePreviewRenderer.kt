package org.oncraft.editor.preview

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ArrayNode
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread
import kotlin.math.cos
import kotlin.math.sin
import org.oncraft.core.errors.Result
import org.oncraft.scene.model.SceneDocument
import org.oncraft.scene.model.SceneDocumentService
import org.oncraft.scene.model.SceneJson

/** Raised by a [PreviewSessionTransport] when no response line arrived in time. */
class PreviewSessionTimeoutException : Exception("scene preview session response timed out")

/**
 * Byte transport for the persistent preview protocol. Production uses a child
 * process; tests inject an in-memory implementation so no GPU is required.
 */
interface PreviewSessionTransport : AutoCloseable {
    /** Write exactly one request line and flush it. */
    fun writeLine(line: String)

    /**
     * Read the next non-empty response line.
     *
     * @return the line, or `null` on EOF.
     * @throws PreviewSessionTimeoutException when no line arrives within
     *   [timeoutMillis].
     */
    @Throws(PreviewSessionTimeoutException::class)
    fun readLine(timeoutMillis: Long): String?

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
 * Child-process transport. A daemon thread drains stdout into a queue so the
 * renderer can apply a deadline without relying on blocking reads, and another
 * drains stderr so diagnostics never mix with the protocol stream.
 */
internal class ProcessPreviewSessionTransport(private val process: Process) : PreviewSessionTransport {

    private val stdin = BufferedWriter(OutputStreamWriter(process.outputStream, StandardCharsets.UTF_8))
    private val lines = LinkedBlockingQueue<Any>()
    private val eof = Any()
    private val stderrText = StringBuilder()

    private val stdoutReader = thread(isDaemon = true, name = "scene-preview-session-stdout") {
        try {
            BufferedReader(InputStreamReader(process.inputStream, StandardCharsets.UTF_8)).use { reader ->
                while (true) {
                    val line = reader.readLine() ?: break
                    lines.put(line)
                }
            }
        } catch (_: Exception) {
            // Process killed or pipe closed; EOF is signalled below.
        } finally {
            lines.put(eof)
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
        val item = lines.poll(timeoutMillis, TimeUnit.MILLISECONDS)
            ?: throw PreviewSessionTimeoutException()
        if (item === eof) return null
        return item as String
    }

    override fun isAlive(): Boolean = process.isAlive

    override fun diagnostics(): String = synchronized(stderrText) { stderrText.toString() }

    override fun kill() {
        runCatching { process.destroyForcibly() }
    }

    override fun close() {
        runCatching { stdin.close() }
        kill()
        stdoutReader.join(CLOSE_JOIN_MILLIS)
        stderrReader.join(CLOSE_JOIN_MILLIS)
    }

    private companion object {
        const val STDERR_LIMIT = 8 * 1024
        const val CLOSE_JOIN_MILLIS = 2_000L
    }
}

/**
 * Persistent scene preview renderer.
 *
 * Starts `oncraft-scene-preview --session` once, sends one request line per
 * [render] call and correlates the response by `id`. The Rust side keeps a
 * single wgpu device across requests. Requests use the inline (`inlinePng`)
 * protocol by default: the PNG travels as base64 in the response, so no
 * temporary file is created. If the binary predates inline mode, the renderer
 * retries once through the original `outputPath` contract and remembers the
 * downgrade. If the session cannot start at all (for example an older binary
 * without `--session`), this renderer reports the reason through
 * [sessionDegradedReason] and delegates to the existing one-shot
 * [ProcessScenePreviewRenderer].
 *
 * Cancellation cannot abort a frame already executing inside the child. It is
 * observed after the response arrives, and the controller already discards that
 * result by revision. Timeouts kill the child so the next request can restart
 * it; normal EOF and [close] always terminate it.
 */
class SessionScenePreviewRenderer(
    private val binaryPath: Path? = null,
    private val timeoutMillis: Long = ProcessScenePreviewRenderer.DEFAULT_TIMEOUT_MILLIS,
    private val service: SceneDocumentService = SceneDocumentService(),
    private val tempDirectory: Path? = null,
    private val maxInlinePngBytes: Int = MAX_INLINE_PNG_BYTES,
    private val decoder: (ByteArray) -> Result<PreviewImage> = PreviewImageDecoder::decode,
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
    }

    private val lock = Any()
    private val nextId = AtomicLong(0)
    private val cancelled = AtomicBoolean(false)
    private var transport: PreviewSessionTransport? = null
    private var fallbackRenderer: ScenePreviewRenderer? = null
    private var sessionServed = false

    @Volatile
    private var closed = false

    /** Non-null once the persistent session has been permanently degraded. */
    @Volatile
    var sessionDegradedReason: String? = null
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
        // A child frame cannot be aborted mid-render; the caller's revision
        // check discards the result. Never kill the shared session here.
        cancelled.set(true)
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
        if (closed) {
            return failure(PreviewErrorKind.PROCESS, "scene preview session is closed")
        }
        sessionDegradedReason?.let {
            return fallback().render(document, camera, width, height)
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

        val useInline = !inlineUnsupported &&
            width <= MAX_INLINE_DIMENSION &&
            height <= MAX_INLINE_DIMENSION
        if (useInline) {
            val inlineAttempt = attempt(binary, document, camera, width, height, inline = true)
            if (inlineAttempt.outcome == Outcome.STARTUP_FAILED) {
                degrade(inlineAttempt.reason)
                return fallback().render(document, camera, width, height)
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
                return fallback().render(document, camera, width, height)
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
            return fallback().render(document, camera, width, height)
        }
        return fileAttempt.result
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
                Files.createTempFile(tempDirectory, TEMP_PREFIX, TEMP_SUFFIX)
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

    private fun isInlineContractRejection(result: Result<PreviewImage>): Boolean =
        ((result as? Result.Failure)?.error as? PreviewException)?.kind ==
            PreviewErrorKind.INVALID_REQUEST

    private fun markInlineUnsupported() {
        synchronized(lock) {
            inlineUnsupported = true
            if (inlineUnsupportedReason == null) {
                inlineUnsupportedReason =
                    "scene preview session rejected inlinePng; using the outputPath fallback"
                System.err.println("oncraft-editor: $inlineUnsupportedReason")
            }
        }
    }

    override fun close() {
        closed = true
        cancelled.set(true)
        synchronized(lock) {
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

    private fun runSession(
        binary: Path,
        document: SceneDocument,
        camera: PreviewCamera,
        width: Int,
        height: Int,
        output: Path?,
        inline: Boolean,
    ): Attempt {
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
        existing?.close()
        transport = null
        val started = transportFactory.start(binary)
        transport = started
        return started
    }

    private fun resetTransport() {
        val current = transport
        transport = null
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

        if (inline) {
            root.put("inlinePng", true)
        } else {
            root.put("outputPath", requireNotNull(output) { "file mode requires an output path" }.toString())
        }
        root.put("width", width)
        root.put("height", height)
        return protocolMapper.writeValueAsString(root)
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
        /** Mirrors `MAX_INLINE_PNG_BYTES` in the Rust session protocol. */
        const val MAX_INLINE_PNG_BYTES: Int = 32 * 1024 * 1024

        /** Mirrors `MAX_INLINE_DIMENSION`; larger frames use `outputPath`. */
        const val MAX_INLINE_DIMENSION: Int = 4_096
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
