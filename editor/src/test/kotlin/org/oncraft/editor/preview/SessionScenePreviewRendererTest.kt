package org.oncraft.editor.preview

import com.fasterxml.jackson.databind.ObjectMapper
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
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
    fun `responses are correlated by id and one transport serves both requests`() {
        val starts = AtomicInteger(0)
        lateinit var session: FakeSessionTransport
        val factory = PreviewSessionTransportFactory {
            starts.incrementAndGet()
            FakeSessionTransport(onRequest = { line ->
                val id = idOf(line)
                val output = Path.of(mapper.readTree(line).path("outputPath").asText())
                // A stale response for an older id must be skipped, not decoded.
                listOf(okResponse("preview-stale", output), okResponse(id, output))
            }).also { session = it }
        }
        val renderer = renderer(factory)

        val first = renderer.render(document, PreviewCamera(yawDeg = 10f), 8, 6)
        val second = renderer.render(document, PreviewCamera(yawDeg = 75f), 8, 6)

        assertTrue(first.isSuccess(), failureText(first))
        assertTrue(second.isSuccess(), failureText(second))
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
            firstRequest.path("camera").path("position").toString() !=
                secondRequest.path("camera").path("position").toString(),
            "different cameras must produce different request positions",
        )
    }

    @Test
    fun `error response surfaces its code and message and the session survives`() {
        val starts = AtomicInteger(0)
        val factory = PreviewSessionTransportFactory {
            starts.incrementAndGet()
            FakeSessionTransport(onRequest = { line ->
                val id = idOf(line)
                if (idOf(line).endsWith("1")) {
                    listOf(
                        mapper.createObjectNode().apply {
                            put("version", 1)
                            put("id", id)
                            put("ok", false)
                            putObject("error").apply {
                                put("code", "SCENE_ERROR")
                                put("message", "scene is invalid")
                            }
                        }.toString(),
                    )
                } else {
                    val output = Path.of(mapper.readTree(line).path("outputPath").asText())
                    listOf(okResponse(id, output))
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
                val output = Path.of(mapper.readTree(line).path("outputPath").asText())
                listOf(okResponse(idOf(line), output))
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
        fallback: ScenePreviewRenderer? = null,
    ): SessionScenePreviewRenderer = SessionScenePreviewRenderer(
        binaryPath = binary,
        timeoutMillis = timeoutMillis,
        tempDirectory = temp,
        transportFactory = factory,
        resolveBinary = { binary },
        describeBinary = { "explicit: $binary" },
        fallbackFactory = { fallback ?: FakeScenePreviewRenderer() },
    )

    private fun idOf(line: String): String = mapper.readTree(line).path("id").asText()

    private fun okResponse(id: String, output: Path): String {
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

    private fun failureKind(result: Result<PreviewImage>): PreviewErrorKind =
        ((result as Result.Failure).error as PreviewException).kind

    private fun failureText(result: Result<PreviewImage>): String =
        ((result as? Result.Failure)?.error as? PreviewException)?.message.orEmpty()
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
