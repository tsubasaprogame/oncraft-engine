package org.oncraft.editor.preview

import com.fasterxml.jackson.databind.ObjectMapper
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir
import org.oncraft.core.errors.Result
import org.oncraft.scene.model.SceneDocument

class SessionScenePreviewRendererTest {

    @TempDir
    lateinit var temp: Path

    private val document = SceneDocument(id = "session-test", name = "Session Test")
    private val binary: Path get() = writeBinary(temp.resolve("oncraft-scene-preview.exe"))
    private val mapper = ObjectMapper()

    @Test
    fun `inline responses are correlated by id and one transport serves both requests`() {
        val starts = AtomicInteger(0)
        lateinit var session: FakeSessionTransport
        val factory = PreviewSessionTransportFactory {
            starts.incrementAndGet()
            FakeSessionTransport(onRequest = { line ->
                val id = idOf(line)
                // A stale response for an older id must be skipped, not decoded.
                listOf(inlineOkResponse("preview-stale"), inlineOkResponse(id))
            }).also { session = it }
        }
        val renderer = renderer(factory)

        val first = renderer.render(document, PreviewCamera(yawDeg = 10f), 8, 6)
        val second = renderer.render(document, PreviewCamera(yawDeg = 75f), 8, 6)

        assertTrue(first.isSuccess(), failureText(first))
        assertTrue(second.isSuccess(), failureText(second))
        assertEquals(8, successImage(first).width)
        assertEquals(6, successImage(first).height)
        assertEquals(1, starts.get(), "the session transport must be reused")
        assertEquals(2, session.written.size)
        assertEquals(2, session.written.map(::idOf).distinct().size)
        val firstRequest = mapper.readTree(session.written[0])
        val secondRequest = mapper.readTree(session.written[1])
        assertEquals(1, firstRequest.path("version").asInt())
        assertEquals(1, firstRequest.path("scene").path("version").asInt())
        assertEquals(3, firstRequest.path("camera").path("position").size())
        assertEquals(8, firstRequest.path("width").asInt())
        assertEquals(6, firstRequest.path("height").asInt())
        assertTrue(
            firstRequest.path("inlinePng").asBoolean(false),
            "the session must request an inline PNG by default",
        )
        assertTrue(
            !firstRequest.has("outputPath"),
            "inline requests must not name an output file",
        )
        assertTrue(
            firstRequest.path("camera").path("position").toString() !=
                secondRequest.path("camera").path("position").toString(),
            "different cameras must produce different request positions",
        )
    }

    @Test
    fun `inline mode decodes in memory without touching the temp directory`() {
        val sessionTemp = temp.resolve("inline-tmp")
        Files.createDirectories(sessionTemp)
        val factory = PreviewSessionTransportFactory {
            FakeSessionTransport(onRequest = { line -> listOf(inlineOkResponse(idOf(line))) })
        }
        val renderer = renderer(factory, tempDirectory = sessionTemp)

        val result = renderer.render(document, PreviewCamera.DEFAULT, 8, 6)

        assertTrue(result.isSuccess(), failureText(result))
        assertEquals(8, successImage(result).width)
        assertEquals(6, successImage(result).height)
        assertTrue(
            filesIn(sessionTemp).isEmpty(),
            "inline rendering must not create temp files, found ${filesIn(sessionTemp)}",
        )
    }

    @Test
    fun `error response surfaces its code and message and the session survives`() {
        val starts = AtomicInteger(0)
        val factory = PreviewSessionTransportFactory {
            starts.incrementAndGet()
            FakeSessionTransport(onRequest = { line ->
                val id = idOf(line)
                if (id.endsWith("1")) {
                    listOf(errorResponse(id, "SCENE_ERROR", "scene is invalid"))
                } else {
                    listOf(inlineOkResponse(id))
                }
            })
        }
        val renderer = renderer(factory)

        val failed = renderer.render(document, PreviewCamera.DEFAULT, 8, 6)
        val recovered = renderer.render(document, PreviewCamera.DEFAULT, 8, 6)

        assertEquals(PreviewErrorKind.SCENE, failureKind(failed))
        assertTrue(failureText(failed).contains("scene is invalid"))
        assertTrue(recovered.isSuccess(), failureText(recovered))
        assertEquals(1, starts.get(), "an error response must not restart the session")
    }

    @Test
    fun `checksum mismatch is rejected and the next request still succeeds`() {
        val starts = AtomicInteger(0)
        var calls = 0
        val factory = PreviewSessionTransportFactory {
            starts.incrementAndGet()
            FakeSessionTransport(onRequest = { line ->
                calls += 1
                val id = idOf(line)
                if (calls == 1) {
                    listOf(inlineOkResponse(id, shaOverride = "0".repeat(64)))
                } else {
                    listOf(inlineOkResponse(id))
                }
            })
        }
        val renderer = renderer(factory)

        val failed = renderer.render(document, PreviewCamera.DEFAULT, 8, 6)
        val recovered = renderer.render(document, PreviewCamera.DEFAULT, 8, 6)

        assertEquals(PreviewErrorKind.RENDER_IO, failureKind(failed))
        assertTrue(failureText(failed).contains("checksum mismatch"))
        assertTrue(recovered.isSuccess(), failureText(recovered))
        assertEquals(1, starts.get(), "a checksum mismatch must not restart the session")
    }

    @Test
    fun `malformed base64 is a decode failure and the session survives`() {
        var calls = 0
        val factory = PreviewSessionTransportFactory {
            FakeSessionTransport(onRequest = { line ->
                calls += 1
                val id = idOf(line)
                if (calls == 1) {
                    listOf(inlineOkResponse(id, pngBase64 = "!!!not-base64!!!"))
                } else {
                    listOf(inlineOkResponse(id))
                }
            })
        }
        val renderer = renderer(factory)

        val failed = renderer.render(document, PreviewCamera.DEFAULT, 8, 6)
        val recovered = renderer.render(document, PreviewCamera.DEFAULT, 8, 6)

        assertEquals(PreviewErrorKind.DECODE, failureKind(failed))
        assertTrue(failureText(failed).contains("not valid base64"))
        assertTrue(recovered.isSuccess(), failureText(recovered))
    }

    @Test
    fun `oversized inline payloads are rejected before decoding`() {
        // 258 bytes encode to exactly the 344-char ceiling for a 256-byte
        // limit, so this exercises the decoded-byte guard, not the char guard.
        val tooManyBytes = Base64.getEncoder().encodeToString(ByteArray(258))
        val byteFactory = PreviewSessionTransportFactory {
            FakeSessionTransport(onRequest = { line ->
                listOf(inlineOkResponse(idOf(line), pngBase64 = tooManyBytes))
            })
        }
        val byteLimited = renderer(byteFactory, maxInlinePngBytes = 256)

        val byBytes = byteLimited.render(document, PreviewCamera.DEFAULT, 8, 6)
        assertEquals(PreviewErrorKind.INVALID_REQUEST, failureKind(byBytes))
        assertTrue(failureText(byBytes).contains("inline limit"))

        val tooManyChars = Base64.getEncoder().encodeToString(ByteArray(8))
        val charFactory = PreviewSessionTransportFactory {
            FakeSessionTransport(onRequest = { line ->
                listOf(inlineOkResponse(idOf(line), pngBase64 = tooManyChars))
            })
        }
        val charLimited = renderer(charFactory, maxInlinePngBytes = 3)

        val byChars = charLimited.render(document, PreviewCamera.DEFAULT, 8, 6)
        assertEquals(PreviewErrorKind.INVALID_REQUEST, failureKind(byChars))
        assertTrue(failureText(byChars).contains("inline limit"))
    }

    @Test
    fun `a binary without inline support falls back to outputPath mode once`() {
        val legacyTemp = temp.resolve("legacy-tmp")
        Files.createDirectories(legacyTemp)
        lateinit var session: FakeSessionTransport
        val factory = PreviewSessionTransportFactory {
            FakeSessionTransport(onRequest = { line ->
                val request = mapper.readTree(line)
                val id = idOf(line)
                if (request.path("inlinePng").asBoolean(false)) {
                    listOf(
                        errorResponse(
                            id,
                            "INVALID_REQUEST",
                            "session request is missing outputPath",
                        ),
                    )
                } else {
                    val output = Path.of(request.path("outputPath").asText())
                    listOf(legacyOkResponse(id, output))
                }
            }).also { session = it }
        }
        val renderer = renderer(factory, tempDirectory = legacyTemp)

        val first = renderer.render(document, PreviewCamera.DEFAULT, 8, 6)
        val second = renderer.render(document, PreviewCamera.DEFAULT, 8, 6)

        assertTrue(first.isSuccess(), failureText(first))
        assertTrue(second.isSuccess(), failureText(second))
        val reason = assertNotNull(renderer.inlineUnsupportedReason)
        assertTrue(reason.contains("outputPath"))

        assertEquals(3, session.written.size, "one inline probe, one retry, one downgraded render")
        val probe = mapper.readTree(session.written[0])
        assertTrue(probe.path("inlinePng").asBoolean(false), "the first attempt must be inline")
        assertTrue(probe.path("outputPath").isMissingNode, "the inline probe must not set outputPath")
        val retry = mapper.readTree(session.written[1])
        assertTrue(!retry.path("inlinePng").asBoolean(false), "the retry must use the legacy contract")
        assertTrue(!retry.path("outputPath").asText().isBlank(), "the retry must write a file")
        val downgraded = mapper.readTree(session.written[2])
        assertTrue(
            !downgraded.path("inlinePng").asBoolean(false),
            "after the downgrade every render uses outputPath",
        )
        assertTrue(!downgraded.path("outputPath").asText().isBlank())
        assertTrue(
            filesIn(legacyTemp).isEmpty(),
            "file-mode temp PNGs must be deleted, found ${filesIn(legacyTemp)}",
        )
    }

    @Test
    fun `timeout kills the session and reports a timeout`() {
        lateinit var session: FakeSessionTransport
        val factory = PreviewSessionTransportFactory {
            FakeSessionTransport(onRequest = { emptyList() }).also { session = it }
        }
        val renderer = renderer(factory, timeoutMillis = 40)

        val result = renderer.render(document, PreviewCamera.DEFAULT, 8, 6)

        assertEquals(PreviewErrorKind.TIMEOUT, failureKind(result))
        assertTrue(failureText(result).contains("timed out"))
        assertTrue(session.killed, "a timed-out session must be killed")
        assertNull(renderer.sessionDegradedReason, "a timeout is not a permanent startup failure")
    }

    @Test
    fun `close terminates the child process and rejects further renders`() {
        lateinit var session: FakeSessionTransport
        val factory = PreviewSessionTransportFactory {
            FakeSessionTransport(onRequest = { line ->
                listOf(inlineOkResponse(idOf(line)))
            }).also { session = it }
        }
        val renderer = renderer(factory)
        assertTrue(renderer.render(document, PreviewCamera.DEFAULT, 8, 6).isSuccess())

        renderer.close()

        assertTrue(session.closed, "close must close the transport")
        val afterClose = renderer.render(document, PreviewCamera.DEFAULT, 8, 6)
        assertEquals(PreviewErrorKind.PROCESS, failureKind(afterClose))
        assertTrue(failureText(afterClose).contains("closed"))
    }

    @Test
    fun `startup failure degrades to one-shot and reports it honestly`() {
        val starts = AtomicInteger(0)
        val factory = PreviewSessionTransportFactory {
            starts.incrementAndGet()
            throw IOException("binary has no --session flag")
        }
        val fallback = FakeScenePreviewRenderer()
        val renderer = renderer(factory, fallback = fallback)

        val first = renderer.render(document, PreviewCamera.DEFAULT, 8, 6)
        val second = renderer.render(document, PreviewCamera.DEFAULT, 8, 6)

        assertTrue(first.isSuccess(), failureText(first))
        assertTrue(second.isSuccess(), failureText(second))
        assertEquals(1, starts.get(), "a failed session start is not retried")
        assertEquals(2, fallback.calls, "subsequent requests use the one-shot fallback")
        val reason = assertNotNull(renderer.sessionDegradedReason)
        assertTrue(reason.contains("one-shot preview"))
        assertTrue(reason.contains("binary has no --session flag"))
    }

    @Test
    fun `a session that exits before its first response degrades to one-shot`() {
        val factory = PreviewSessionTransportFactory {
            FakeSessionTransport(onRequest = { emptyList() }, eof = true)
        }
        val fallback = FakeScenePreviewRenderer()
        val renderer = renderer(factory, fallback = fallback)

        val result = renderer.render(document, PreviewCamera.DEFAULT, 8, 6)

        assertTrue(result.isSuccess(), failureText(result))
        assertEquals(1, fallback.calls)
        val reason = assertNotNull(renderer.sessionDegradedReason)
        assertTrue(reason.contains("--session"))
    }

    private fun renderer(
        factory: PreviewSessionTransportFactory,
        timeoutMillis: Long = 1_000L,
        tempDirectory: Path? = null,
        maxInlinePngBytes: Int = DEFAULT_MAX_INLINE_PNG_BYTES,
        fallback: ScenePreviewRenderer? = null,
    ): SessionScenePreviewRenderer = SessionScenePreviewRenderer(
        binaryPath = binary,
        timeoutMillis = timeoutMillis,
        tempDirectory = tempDirectory,
        maxInlinePngBytes = maxInlinePngBytes,
        transportFactory = factory,
        resolveBinary = { binary },
        describeBinary = { "explicit: $binary" },
        fallbackFactory = { fallback ?: FakeScenePreviewRenderer() },
    )

    private fun idOf(line: String): String = mapper.readTree(line).path("id").asText()

    private fun inlineOkResponse(
        id: String,
        pngBase64: String? = null,
        shaOverride: String? = null,
    ): String {
        val bytes = previewPngBytes(8, 6)
        val encoded = pngBase64 ?: Base64.getEncoder().encodeToString(bytes)
        val sha = shaOverride ?: MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return mapper.createObjectNode().apply {
            put("version", 1)
            put("id", id)
            put("ok", true)
            put("inlinePng", true)
            put("pngBase64", encoded)
            put("width", 8)
            put("height", 6)
            put("sha256", sha)
        }.toString()
    }

    private fun legacyOkResponse(id: String, output: Path): String {
        val bytes = previewPngBytes(8, 6)
        Files.write(output, bytes)
        val sha = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return mapper.createObjectNode().apply {
            put("version", 1)
            put("id", id)
            put("ok", true)
            put("outputPath", output.toString())
            put("width", 8)
            put("height", 6)
            put("sha256", sha)
        }.toString()
    }

    private fun errorResponse(id: String, code: String, message: String): String =
        mapper.createObjectNode().apply {
            put("version", 1)
            put("id", id)
            put("ok", false)
            putObject("error").apply {
                put("code", code)
                put("message", message)
            }
        }.toString()

    private fun filesIn(directory: Path): List<String> =
        Files.list(directory).use { stream ->
            stream.map { it.fileName.toString() }.toList()
        }

    private fun successImage(result: Result<PreviewImage>): PreviewImage =
        (result as Result.Success<PreviewImage>).value

    private fun failureKind(result: Result<PreviewImage>): PreviewErrorKind =
        ((result as Result.Failure).error as PreviewException).kind

    private fun failureText(result: Result<PreviewImage>): String =
        ((result as? Result.Failure)?.error as? PreviewException)?.message.orEmpty()

    private companion object {
        const val DEFAULT_MAX_INLINE_PNG_BYTES = 32 * 1024 * 1024
    }
}

private class FakeSessionTransport(
    private val onRequest: (String) -> List<String>,
    private val eof: Boolean = false,
) : PreviewSessionTransport {

    private val responses = ArrayDeque<String>()
    val written = CopyOnWriteArrayList<String>()

    @Volatile
    var closed: Boolean = false
        private set

    @Volatile
    var killed: Boolean = false
        private set

    @Volatile
    private var alive: Boolean = true

    override fun writeLine(line: String) {
        written += line
        responses.addAll(onRequest(line))
    }

    override fun readLine(timeoutMillis: Long): String? {
        responses.removeFirstOrNull()?.let { return it }
        if (eof) return null
        Thread.sleep(minOf(timeoutMillis, 5L))
        throw PreviewSessionTimeoutException()
    }

    override fun isAlive(): Boolean = alive

    override fun kill() {
        killed = true
        alive = false
    }

    override fun close() {
        closed = true
        alive = false
    }
}
