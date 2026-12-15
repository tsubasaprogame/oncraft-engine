package org.oncraft.editor.preview

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.ArrayDeque
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail
import org.junit.jupiter.api.io.TempDir
import org.oncraft.core.errors.Result
import org.oncraft.scene.model.SceneDocument

class SessionScenePreviewRendererTest {

    @TempDir
    lateinit var temp: Path

    private val document = SceneDocument(id = "session-test", name = "Session Test")
    private val editedDocument = SceneDocument(id = "session-test", name = "Edited Session Test")
    private val binary: Path get() = writeBinary(temp.resolve("oncraft-scene-preview.exe"))
    private val mapper = ObjectMapper()

    @Test
    fun `v2 raw frames are correlated by id and one transport serves both requests`() {
        val starts = AtomicInteger(0)
        lateinit var session: FakeSessionTransport
        val factory = PreviewSessionTransportFactory {
            starts.incrementAndGet()
            FakeSessionTransport(onRequest = handler@{ line ->
                val request = mapper.readTree(line)
                if (request.path("type").asText("") == "cancel") {
                    return@handler listOf(ServerOutput.Line(cancelAck(request.path("revision").asLong())))
                }
                buildList {
                    add(ServerOutput.Line(cancelAck(99)))
                    addAll(
                        v2FrameResponse(
                            id = "preview-stale",
                            payload = rawFrame(8, 6),
                            sceneRevision = 1,
                            requestRevision = 1,
                        ),
                    )
                    addAll(v2SuccessFor(line))
                }
            }).also { session = it }
        }
        val renderer = renderer(factory)

        val first = renderer.render(document, PreviewCamera(yawDeg = 10f), 8, 6, revision = 10)
        val second = renderer.render(document, PreviewCamera(yawDeg = 75f), 8, 6, revision = 11)

        assertTrue(first.isSuccess(), failureText(first))
        assertTrue(second.isSuccess(), failureText(second))
        assertEquals(8, successImage(first).width)
        assertEquals(6, successImage(first).height)
        assertEquals(1, starts.get(), "the session transport must be reused")
        assertEquals(2, session.written.size)
        assertEquals(2, session.written.map(::idOf).distinct().size)
        assertEquals(null, renderer.v2FallbackReason)
        assertEquals(2, renderer.sessionProtocolVersion)

        val firstRequest = mapper.readTree(session.written[0])
        val secondRequest = mapper.readTree(session.written[1])
        assertEquals(2, firstRequest.path("version").asInt())
        assertEquals(1, firstRequest.path("scene").path("version").asInt())
        assertEquals(1L, firstRequest.path("sceneRevision").asLong())
        assertEquals(10L, firstRequest.path("revision").asLong())
        assertEquals(3, firstRequest.path("camera").path("position").size())
        assertEquals(8, firstRequest.path("width").asInt())
        assertEquals(6, firstRequest.path("height").asInt())
        assertFalse(firstRequest.has("inlinePng"), "v2 requests must not ask for PNG")
        assertFalse(firstRequest.has("outputPath"), "v2 requests must not write files")
        assertTrue(firstRequest.has("scene"), "the first v2 request must include the scene")

        assertEquals(2, secondRequest.path("version").asInt())
        assertEquals(1L, secondRequest.path("sceneRevision").asLong())
        assertEquals(11L, secondRequest.path("revision").asLong())
        assertFalse(secondRequest.has("scene"), "a camera-only update must omit the scene payload")
        assertTrue(
            firstRequest.path("camera").path("position").toString() !=
                secondRequest.path("camera").path("position").toString(),
            "different cameras must produce different request positions",
        )
    }

    @Test
    fun `scene edits advance sceneRevision and a new session resends the scene`() {
        lateinit var firstSession: FakeSessionTransport
        val sessions = CopyOnWriteArrayList<FakeSessionTransport>()
        val factory = PreviewSessionTransportFactory {
            FakeSessionTransport(onRequest = handler@{ line ->
                val request = mapper.readTree(line)
                if (request.path("type").asText("") == "cancel") {
                    return@handler listOf(ServerOutput.Line(cancelAck(request.path("revision").asLong())))
                }
                v2SuccessFor(line)
            }).also {
                sessions += it
                if (sessions.size == 1) firstSession = it
            }
        }
        val renderer = renderer(factory)

        assertTrue(renderer.render(document, PreviewCamera.DEFAULT, 8, 6, revision = 1).isSuccess())
        assertTrue(renderer.render(document, PreviewCamera(yawDeg = 30f), 8, 6, revision = 2).isSuccess())
        assertTrue(renderer.render(editedDocument, PreviewCamera.DEFAULT, 8, 6, revision = 3).isSuccess())
        assertTrue(renderer.render(editedDocument, PreviewCamera(yawDeg = 30f), 8, 6, revision = 4).isSuccess())

        val firstSessionRequests = firstSession.written.map(mapper::readTree)
        assertEquals(listOf(true, false, true, false), firstSessionRequests.map { it.has("scene") })
        assertEquals(listOf(1L, 1L, 2L, 2L), firstSessionRequests.map { it.path("sceneRevision").asLong() })
        assertEquals(listOf(1L, 2L, 3L, 4L), firstSessionRequests.map { it.path("revision").asLong() })

        // Simulate the child process dying; the next v2 request reuses the
        // same sceneRevision deterministically, but must resend the scene.
        firstSession.kill()
        assertTrue(renderer.render(editedDocument, PreviewCamera(yawDeg = 40f), 8, 6, revision = 5).isSuccess())
        assertEquals(2, sessions.size)
        val newSessionRequest = mapper.readTree(sessions[1].written.single())
        assertTrue(newSessionRequest.has("scene"), "a fresh session has no cached scene plan")
        assertEquals(2L, newSessionRequest.path("sceneRevision").asLong())
        assertEquals(5L, newSessionRequest.path("revision").asLong())
    }

    @Test
    fun `identical scene, camera and revision produce identical v2 request bytes`() {
        val requests = mutableListOf<String>()
        fun makeRenderer(): SessionScenePreviewRenderer {
            val factory = PreviewSessionTransportFactory {
                FakeSessionTransport(onRequest = handler@{ line ->
                    val request = mapper.readTree(line)
                    if (request.path("type").asText("") == "cancel") {
                        return@handler listOf(ServerOutput.Line(cancelAck(request.path("revision").asLong())))
                    }
                    requests += line
                    v2SuccessFor(line)
                })
            }
            return renderer(factory)
        }

        val firstRenderer = makeRenderer()
        val secondRenderer = makeRenderer()
        val camera = PreviewCamera(yawDeg = 33f, pitchDeg = -12f, distance = 18f)
        assertTrue(firstRenderer.render(document, camera, 8, 6, revision = 42).isSuccess())
        assertTrue(secondRenderer.render(document, camera, 8, 6, revision = 42).isSuccess())

        assertEquals(2, requests.size)
        assertEquals(requests[0], requests[1])
    }

    @Test
    fun `v2 raw decode never touches the temp directory`() {
        val sessionTemp = temp.resolve("v2-tmp")
        Files.createDirectories(sessionTemp)
        val factory = PreviewSessionTransportFactory {
            FakeSessionTransport(onRequest = handler@{ line ->
                val request = mapper.readTree(line)
                if (request.path("type").asText("") == "cancel") {
                    return@handler listOf(ServerOutput.Line(cancelAck(request.path("revision").asLong())))
                }
                v2SuccessFor(line)
            })
        }
        val renderer = renderer(factory, tempDirectory = sessionTemp)

        val result = renderer.render(document, PreviewCamera.DEFAULT, 8, 6)

        assertTrue(result.isSuccess(), failureText(result))
        assertEquals(8, successImage(result).width)
        assertEquals(6, successImage(result).height)
        assertTrue(
            filesIn(sessionTemp).isEmpty(),
            "v2 raw rendering must not create temp files, found ${filesIn(sessionTemp)}",
        )
    }

    @Test
    fun `v2 error response surfaces its code and message and the session survives`() {
        val starts = AtomicInteger(0)
        val factory = PreviewSessionTransportFactory {
            starts.incrementAndGet()
            FakeSessionTransport(onRequest = handler@{ line ->
                val request = mapper.readTree(line)
                if (request.path("type").asText("") == "cancel") {
                    return@handler listOf(ServerOutput.Line(cancelAck(request.path("revision").asLong())))
                }
                val id = request.path("id").asText()
                if (id.endsWith("1")) {
                    listOf(ServerOutput.Line(errorResponse(id, "SCENE_ERROR", "scene is invalid", version = 2)))
                } else {
                    v2SuccessFor(line)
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
    fun `v2 error CANCELLED maps to the cancelled failure kind`() {
        val factory = PreviewSessionTransportFactory {
            FakeSessionTransport(onRequest = handler@{ line ->
                val request = mapper.readTree(line)
                if (request.path("type").asText("") == "cancel") {
                    return@handler listOf(ServerOutput.Line(cancelAck(request.path("revision").asLong())))
                }
                listOf(
                    ServerOutput.Line(
                        errorResponse(
                            id = request.path("id").asText(),
                            code = "CANCELLED",
                            message = "preview revision 1 was cancelled",
                            version = 2,
                        ),
                    ),
                )
            })
        }
        val renderer = renderer(factory)

        val result = renderer.render(document, PreviewCamera.DEFAULT, 8, 6)

        assertEquals(PreviewErrorKind.CANCELLED, failureKind(result))
        assertTrue(failureText(result).contains("cancelled"))
    }

    @Test
    fun `v2 checksum mismatch is rejected and the next request still succeeds`() {
        val starts = AtomicInteger(0)
        var calls = 0
        val factory = PreviewSessionTransportFactory {
            starts.incrementAndGet()
            FakeSessionTransport(onRequest = handler@{ line ->
                val request = mapper.readTree(line)
                if (request.path("type").asText("") == "cancel") {
                    return@handler listOf(ServerOutput.Line(cancelAck(request.path("revision").asLong())))
                }
                calls += 1
                if (calls == 1) {
                    v2SuccessFor(line, shaOverride = "0".repeat(64))
                } else {
                    v2SuccessFor(line)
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
    fun `v2 response header mismatches are rejected without losing stream framing`() {
        val mismatches = listOf(
            "format" to PreviewErrorKind.PROCESS,
            "width" to PreviewErrorKind.PROCESS,
            "sceneRevision" to PreviewErrorKind.PROCESS,
            "requestRevision" to PreviewErrorKind.PROCESS,
            "byteLength" to PreviewErrorKind.PROCESS,
        )
        for ((field, expectedKind) in mismatches) {
            var calls = 0
            val starts = AtomicInteger(0)
            val factory = PreviewSessionTransportFactory {
                starts.incrementAndGet()
                FakeSessionTransport(onRequest = handler@{ line ->
                    val request = mapper.readTree(line)
                    if (request.path("type").asText("") == "cancel") {
                        return@handler listOf(ServerOutput.Line(cancelAck(request.path("revision").asLong())))
                    }
                    calls += 1
                    if (calls != 1) return@handler v2SuccessFor(line)
                    when (field) {
                        "format" -> v2SuccessFor(line, format = "png")
                        "width" -> v2FrameResponse(
                            id = request.path("id").asText(),
                            payload = rawFrame(7, 6),
                            width = 7,
                            height = 6,
                            sceneRevision = request.path("sceneRevision").asLong(),
                            requestRevision = request.path("revision").asLong(),
                        )
                        "sceneRevision" -> v2SuccessFor(
                            line,
                            sceneRevisionOverride = request.path("sceneRevision").asLong() + 9,
                        )
                        "requestRevision" -> v2SuccessFor(
                            line,
                            requestRevisionOverride = request.path("revision").asLong() + 9,
                        )
                        "byteLength" -> {
                            val payload = rawFrame(8, 6) + ByteArray(4)
                            v2FrameResponse(
                                id = request.path("id").asText(),
                                payload = payload,
                                sceneRevision = request.path("sceneRevision").asLong(),
                                requestRevision = request.path("revision").asLong(),
                            )
                        }
                        else -> error("unknown field $field")
                    }
                })
            }
            val renderer = renderer(factory)

            val failed = renderer.render(document, PreviewCamera.DEFAULT, 8, 6)
            val recovered = renderer.render(document, PreviewCamera.DEFAULT, 8, 6)

            assertEquals(expectedKind, failureKind(failed), "field $field: ${failureText(failed)}")
            assertTrue(recovered.isSuccess(), "field $field must keep the stream framed: ${failureText(recovered)}")
            assertEquals(1, starts.get(), "field $field must not restart the session")
        }
    }

    @Test
    fun `v2 invalid frame length is a framing error and resets the session`() {
        val transports = CopyOnWriteArrayList<FakeSessionTransport>()
        val factory = PreviewSessionTransportFactory {
            FakeSessionTransport(onRequest = handler@{ line ->
                val request = mapper.readTree(line)
                if (request.path("type").asText("") == "cancel") {
                    return@handler listOf(ServerOutput.Line(cancelAck(request.path("revision").asLong())))
                }
                if (transports.size == 1) {
                    val header = mapper.createObjectNode().apply {
                        put("version", 2)
                        put("id", request.path("id").asText())
                        put("ok", true)
                        put("format", "rawRgba8")
                        put("sceneRevision", request.path("sceneRevision").asLong())
                        put("requestRevision", request.path("revision").asLong())
                        put("cameraOnly", false)
                        put("width", 8)
                        put("height", 6)
                        put("byteLength", 64 * 1024 * 1024 + 1)
                        put("sha256", "0".repeat(64))
                    }.toString()
                    listOf(ServerOutput.Line(header))
                } else {
                    v2SuccessFor(line)
                }
            }).also { transports += it }
        }
        val renderer = renderer(factory)

        val failed = renderer.render(document, PreviewCamera.DEFAULT, 8, 6)
        assertTrue(transports[0].closed, "a framing error must reset the transport")
        assertEquals(PreviewErrorKind.PROCESS, failureKind(failed))
        assertTrue(failureText(failed).contains("byteLength"), failureText(failed))

        val recovered = renderer.render(document, PreviewCamera.DEFAULT, 8, 6)
        assertTrue(recovered.isSuccess(), failureText(recovered))
        assertEquals(2, transports.size)
        assertTrue(
            mapper.readTree(transports[1].written.single()).has("scene"),
            "a restarted v2 session must resend the scene",
        )
    }

    @Test
    fun `truncated v2 raw payload ends the session and reports failure`() {
        val transport = FakeSessionTransport(
            onRequest = handler@{ line ->
                val request = mapper.readTree(line)
                if (request.path("type").asText("") == "cancel") {
                    return@handler listOf(ServerOutput.Line(cancelAck(request.path("revision").asLong())))
                }
                if (request.path("version").asInt() == 2 && request.path("sceneRevision").asLong() == 1L &&
                    request.path("revision").asLong() == 2L
                ) {
                    val payload = rawFrame(8, 6)
                    val header = v2HeaderFor(line, payload.size)
                    listOf(ServerOutput.Line(header), ServerOutput.Bytes(payload.copyOf(10)))
                } else {
                    v2SuccessFor(line)
                }
            },
            eof = true,
        )
        val factory = PreviewSessionTransportFactory { transport }
        val renderer = renderer(factory)

        assertTrue(renderer.render(document, PreviewCamera.DEFAULT, 8, 6, revision = 1).isSuccess())
        val truncated = renderer.render(document, PreviewCamera.DEFAULT, 8, 6, revision = 2)

        assertEquals(PreviewErrorKind.PROCESS, failureKind(truncated))
        assertTrue(failureText(truncated).contains("ended before responding"), failureText(truncated))
        assertTrue(transport.closed, "a truncated response must reset the transport")
    }

    @Test
    fun `cancelActive sends a v2 cancel by revision once and skips its acknowledgement`() {
        val sessions = CopyOnWriteArrayList<FakeSessionTransport>()
        var activeRenderId: String? = null
        var activeRevision: Long = -1L
        var cancelled = false
        lateinit var session: FakeSessionTransport
        val factory = PreviewSessionTransportFactory {
            FakeSessionTransport(onRequest = handler@{ line ->
                val request = mapper.readTree(line)
                if (request.path("type").asText("") == "cancel") {
                    val cancelledRevision = request.path("revision").asLong()
                    val renderId = activeRenderId
                    val outputs = mutableListOf<ServerOutput>(
                        ServerOutput.Line(cancelAck(cancelledRevision)),
                    )
                    if (renderId != null) {
                        cancelled = true
                        outputs += v2FrameResponse(
                            id = renderId,
                            payload = rawFrame(8, 6),
                            sceneRevision = 1,
                            requestRevision = activeRevision,
                        )
                    }
                    return@handler outputs
                }
                if (!cancelled && request.path("revision").asLong() == 7L) {
                    activeRenderId = request.path("id").asText()
                    activeRevision = 7L
                    return@handler emptyList()
                }
                v2SuccessFor(line)
            }).also {
                session = it
                sessions += it
            }
        }
        val renderer = renderer(factory)

        val resultRef = AtomicReference<Result<PreviewImage>>()
        val thread = Thread {
            resultRef.set(renderer.render(document, PreviewCamera.DEFAULT, 8, 6, revision = 7))
        }
        thread.start()
        assertTrue(
            waitUntil {
                sessions.isNotEmpty() &&
                    sessions[0].written.any { idOf(it) == "preview-1" }
            },
            "render request was not written",
        )
        renderer.cancelActive()
        renderer.cancelActive()
        thread.join(5_000)
        assertFalse(thread.isAlive, "cancelled render must return")
        val cancelledResult = resultRef.get() ?: fail("render did not produce a result")
        assertEquals(PreviewErrorKind.CANCELLED, failureKind(cancelledResult))

        val cancelLines = session.written
            .map(mapper::readTree)
            .filter { it.path("type").asText("") == "cancel" }
        assertEquals(1, cancelLines.size, "cancelActive must write one cancel line per active request")
        assertEquals(2, cancelLines[0].path("version").asInt())
        assertEquals(7L, cancelLines[0].path("revision").asLong())

        // The raw payload for the cancelled frame was consumed, so the same
        // transport can serve the next request without restarting.
        val next = renderer.render(document, PreviewCamera(yawDeg = 40f), 8, 6, revision = 8)
        assertTrue(next.isSuccess(), failureText(next))
        assertEquals(1, sessions.size)
    }

    @Test
    fun `cancelActive writes a cancel when the render was already marked cancelled`() {
        val sessionRef = AtomicReference<FakeSessionTransport?>()
        val factory = PreviewSessionTransportFactory {
            FakeSessionTransport(onRequest = handler@{ line ->
                val request = mapper.readTree(line)
                if (request.path("type").asText("") == "cancel") {
                    val id = sessionRef.get()?.written?.firstNotNullOfOrNull { writtenLine ->
                        val node = mapper.readTree(writtenLine)
                        if (node.path("type").asText("") != "cancel") node.path("id").asText()
                        else null
                    } ?: ""
                    return@handler listOf(
                        ServerOutput.Line(cancelAck(request.path("revision").asLong())),
                        ServerOutput.Line(errorResponse(id, "CANCELLED", "preview revision 7 was cancelled", 2)),
                    )
                }
                emptyList()
            }).also { sessionRef.set(it) }
        }
        val renderer = renderer(factory)

        // Calling cancelActive before a render must not poison the next render;
        // cancelling right after the request line is written is handled by the
        // same active-request check.
        renderer.cancelActive()
        val resultRef = AtomicReference<Result<PreviewImage>>()
        val thread = Thread {
            resultRef.set(renderer.render(document, PreviewCamera.DEFAULT, 8, 6, revision = 7))
        }
        thread.start()
        assertTrue(waitUntil { sessionRef.get()?.written?.isNotEmpty() == true })
        renderer.cancelActive()
        thread.join(5_000)
        val result = resultRef.get() ?: fail("render did not produce a result")
        assertEquals(PreviewErrorKind.CANCELLED, failureKind(result))
        val session = assertNotNull(sessionRef.get())
        assertTrue(session.written.any { mapper.readTree(it).path("type").asText("") == "cancel" })
    }

    @Test
    fun `old binary without v2 falls back to inline v1 and stays on v1`() {
        val starts = AtomicInteger(0)
        val factory = PreviewSessionTransportFactory {
            starts.incrementAndGet()
            FakeSessionTransport(onRequest = handler@{ line ->
                val request = mapper.readTree(line)
                if (request.path("version").asInt() == 2) {
                    return@handler listOf(
                        ServerOutput.Line(
                            errorResponse(
                                id = request.path("id").asText(),
                                code = "UNSUPPORTED_VERSION",
                                message = "unsupported session protocol version 2; this binary supports version 1",
                                version = 1,
                            ),
                        ),
                    )
                }
                listOf(ServerOutput.Line(inlineOkResponse(idOf(line))))
            })
        }
        val renderer = renderer(factory)

        val first = renderer.render(document, PreviewCamera.DEFAULT, 8, 6, revision = 1)
        val second = renderer.render(document, PreviewCamera.DEFAULT, 8, 6, revision = 2)

        assertTrue(first.isSuccess(), failureText(first))
        assertTrue(second.isSuccess(), failureText(second))
        val reason = assertNotNull(renderer.v2FallbackReason)
        assertTrue(reason.contains("UNSUPPORTED_VERSION", ignoreCase = true) || reason.contains("v1"))
        assertEquals(1, renderer.sessionProtocolVersion)
        assertEquals(1, starts.get(), "fallback must reuse the same process")
    }

    @Test
    fun `old binary falls back from v2 to v1 inline and then legacy outputPath once`() {
        val legacyTemp = temp.resolve("legacy-tmp")
        Files.createDirectories(legacyTemp)
        lateinit var session: FakeSessionTransport
        val factory = PreviewSessionTransportFactory {
            FakeSessionTransport(onRequest = handler@{ line ->
                val request = mapper.readTree(line)
                if (request.path("version").asInt() == 2) {
                    return@handler listOf(
                        ServerOutput.Line(
                            errorResponse(
                                id = request.path("id").asText(),
                                code = "UNSUPPORTED_VERSION",
                                message = "unsupported session protocol version 2; this binary supports version 1",
                                version = 1,
                            ),
                        ),
                    )
                }
                val id = idOf(line)
                if (request.path("inlinePng").asBoolean(false)) {
                    return@handler listOf(
                        ServerOutput.Line(
                            errorResponse(id, "INVALID_REQUEST", "session request is missing outputPath", 1),
                        ),
                    )
                }
                val output = Path.of(request.path("outputPath").asText())
                listOf(ServerOutput.Line(legacyOkResponse(id, output)))
            }).also { session = it }
        }
        val renderer = renderer(factory, tempDirectory = legacyTemp)

        val first = renderer.render(document, PreviewCamera.DEFAULT, 8, 6)
        val second = renderer.render(document, PreviewCamera.DEFAULT, 8, 6)

        assertTrue(first.isSuccess(), failureText(first))
        assertTrue(second.isSuccess(), failureText(second))
        assertNotNull(renderer.v2FallbackReason)
        val reason = assertNotNull(renderer.inlineUnsupportedReason)
        assertTrue(reason.contains("outputPath"))
        assertEquals(1, renderer.sessionProtocolVersion)

        assertEquals(4, session.written.size, "v2 probe, v1 inline probe, v1 retry, downgraded render")
        val v2Probe = mapper.readTree(session.written[0])
        assertEquals(2, v2Probe.path("version").asInt())
        assertTrue(v2Probe.has("scene"))
        val probe = mapper.readTree(session.written[1])
        assertEquals(1, probe.path("version").asInt())
        assertTrue(probe.path("inlinePng").asBoolean(false), "the first v1 attempt must be inline")
        assertTrue(probe.path("outputPath").isMissingNode, "the inline probe must not set outputPath")
        val retry = mapper.readTree(session.written[2])
        assertTrue(!retry.path("inlinePng").asBoolean(false), "the retry must use the legacy contract")
        assertTrue(!retry.path("outputPath").asText().isBlank(), "the retry must write a file")
        val downgraded = mapper.readTree(session.written[3])
        assertTrue(!downgraded.path("inlinePng").asBoolean(false), "after the downgrade every render uses outputPath")
        assertTrue(!downgraded.path("outputPath").asText().isBlank())
        assertTrue(
            filesIn(legacyTemp).isEmpty(),
            "file-mode temp PNGs must be deleted, found ${filesIn(legacyTemp)}",
        )
    }

    @Test
    fun `v1 fallback inline decodes in memory without touching the temp directory`() {
        val sessionTemp = temp.resolve("inline-tmp")
        Files.createDirectories(sessionTemp)
        val factory = PreviewSessionTransportFactory {
            FakeSessionTransport(onRequest = handler@{ line ->
                val request = mapper.readTree(line)
                if (request.path("version").asInt() == 2) {
                    return@handler listOf(
                        ServerOutput.Line(
                            errorResponse(
                                request.path("id").asText(),
                                "UNSUPPORTED_VERSION",
                                "unsupported session protocol version 2",
                                1,
                            ),
                        ),
                    )
                }
                listOf(ServerOutput.Line(inlineOkResponse(idOf(line))))
            })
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
    fun `v1 fallback malformed base64 is a decode failure and the session survives`() {
        var v1Calls = 0
        val factory = PreviewSessionTransportFactory {
            FakeSessionTransport(onRequest = handler@{ line ->
                val request = mapper.readTree(line)
                if (request.path("version").asInt() == 2) {
                    return@handler listOf(
                        ServerOutput.Line(
                            errorResponse(request.path("id").asText(), "UNSUPPORTED_VERSION", "v2 unsupported", 1),
                        ),
                    )
                }
                v1Calls += 1
                if (v1Calls == 1) {
                    listOf(ServerOutput.Line(inlineOkResponse(idOf(line), pngBase64 = "!!!not-base64!!!")))
                } else {
                    listOf(ServerOutput.Line(inlineOkResponse(idOf(line))))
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
    fun `v1 fallback oversized inline payloads are rejected before decoding`() {
        val tooManyBytes = Base64.getEncoder().encodeToString(ByteArray(258))
        val byteFactory = PreviewSessionTransportFactory {
            FakeSessionTransport(onRequest = handler@{ line ->
                val request = mapper.readTree(line)
                if (request.path("version").asInt() == 2) {
                    return@handler listOf(
                        ServerOutput.Line(
                            errorResponse(request.path("id").asText(), "UNSUPPORTED_VERSION", "v2 unsupported", 1),
                        ),
                    )
                }
                listOf(ServerOutput.Line(inlineOkResponse(idOf(line), pngBase64 = tooManyBytes)))
            })
        }
        val byteLimited = renderer(byteFactory, maxInlinePngBytes = 256)

        val byBytes = byteLimited.render(document, PreviewCamera.DEFAULT, 8, 6)
        assertEquals(PreviewErrorKind.INVALID_REQUEST, failureKind(byBytes))
        assertTrue(failureText(byBytes).contains("inline limit"))

        val tooManyChars = Base64.getEncoder().encodeToString(ByteArray(8))
        val charFactory = PreviewSessionTransportFactory {
            FakeSessionTransport(onRequest = handler@{ line ->
                val request = mapper.readTree(line)
                if (request.path("version").asInt() == 2) {
                    return@handler listOf(
                        ServerOutput.Line(
                            errorResponse(request.path("id").asText(), "UNSUPPORTED_VERSION", "v2 unsupported", 1),
                        ),
                    )
                }
                listOf(ServerOutput.Line(inlineOkResponse(idOf(line), pngBase64 = tooManyChars)))
            })
        }
        val charLimited = renderer(charFactory, maxInlinePngBytes = 3)

        val byChars = charLimited.render(document, PreviewCamera.DEFAULT, 8, 6)
        assertEquals(PreviewErrorKind.INVALID_REQUEST, failureKind(byChars))
        assertTrue(failureText(byChars).contains("inline limit"))
    }

    @Test
    fun `v1 fallback checksum mismatch is rejected`() {
        val factory = PreviewSessionTransportFactory {
            FakeSessionTransport(onRequest = handler@{ line ->
                val request = mapper.readTree(line)
                if (request.path("version").asInt() == 2) {
                    return@handler listOf(
                        ServerOutput.Line(
                            errorResponse(request.path("id").asText(), "UNSUPPORTED_VERSION", "v2 unsupported", 1),
                        ),
                    )
                }
                listOf(
                    ServerOutput.Line(inlineOkResponse(idOf(line), shaOverride = "0".repeat(64))),
                )
            })
        }
        val renderer = renderer(factory)

        val failed = renderer.render(document, PreviewCamera.DEFAULT, 8, 6)

        assertEquals(PreviewErrorKind.RENDER_IO, failureKind(failed))
        assertTrue(failureText(failed).contains("checksum mismatch"))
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
            FakeSessionTransport(onRequest = handler@{ line ->
                val request = mapper.readTree(line)
                if (request.path("type").asText("") == "cancel") {
                    return@handler listOf(ServerOutput.Line(cancelAck(request.path("revision").asLong())))
                }
                v2SuccessFor(line)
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
    fun `oversized requests skip v2 and go straight to the v1 outputPath contract`() {
        lateinit var session: FakeSessionTransport
        val factory = PreviewSessionTransportFactory {
            FakeSessionTransport(onRequest = handler@{ line ->
                listOf(
                    ServerOutput.Line(
                        errorResponse(idOf(line), "INVALID_REQUEST", "v1 path reached", version = 1),
                    ),
                )
            }).also { session = it }
        }
        val renderer = renderer(factory)

        val result = renderer.render(document, PreviewCamera.DEFAULT, width = 4097, height = 8)

        assertEquals(PreviewErrorKind.INVALID_REQUEST, failureKind(result), failureText(result))
        val request = mapper.readTree(session.written.single())
        assertEquals(1, request.path("version").asInt())
        assertFalse(request.has("sceneRevision"), "oversized frames must not probe v2")
        assertFalse(request.path("inlinePng").asBoolean(false))
        assertTrue(request.has("outputPath"), "large v1 frames use outputPath")
        assertNull(renderer.v2FallbackReason)
    }

    @Test
    fun `process transport reads json lines and exact raw bytes from one chunked stream`() {
        val payload = byteArrayOf(0, 10, 13, 255.toByte(), 1, 2, 3, 4, 10, 0)
        val headerText = "{\"ok\":true,\"byteLength\":${payload.size}}"
        val trailingText = "{\"next\":true}"
        val stdout = ByteArrayOutputStream().apply {
            write((headerText + "\r\n").toByteArray(Charsets.UTF_8))
            write(payload)
            write((trailingText + "\n").toByteArray(Charsets.UTF_8))
        }.toByteArray()
        val transport = ProcessPreviewSessionTransport(ByteArrayProcess(stdout))
        try {
            assertEquals(headerText, transport.readLine(1_000))
            val bytes = transport.readBytes(payload.size, 1_000)
            assertTrue(bytes != null && bytes.contentEquals(payload), "raw bytes must be read verbatim")
            assertEquals(trailingText, transport.readLine(1_000))
            assertNull(transport.readLine(1_000))
        } finally {
            transport.close()
        }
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

    private fun rawFrame(width: Int = 8, height: Int = 6): ByteArray {
        val bytes = ByteArray(width * height * 4)
        var pixel = 0
        for (y in 0 until height) {
            for (x in 0 until width) {
                val index = (y * width + x) * 4
                bytes[index] = ((pixel * 17 + 3) and 0xff).toByte()
                bytes[index + 1] = ((pixel * 29 + 5) and 0xff).toByte()
                bytes[index + 2] = ((pixel * 43 + 7) and 0xff).toByte()
                bytes[index + 3] = 0xff.toByte()
                pixel += 1
            }
        }
        return bytes
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private fun v2HeaderFor(
        requestLine: String,
        byteLength: Int,
        payload: ByteArray = rawFrame(mapper.readTree(requestLine).path("width").asInt(), mapper.readTree(requestLine).path("height").asInt()),
        format: String = "rawRgba8",
        widthOverride: Int? = null,
        heightOverride: Int? = null,
        sceneRevisionOverride: Long? = null,
        requestRevisionOverride: Long? = null,
        shaOverride: String? = null,
    ): String {
        val request = mapper.readTree(requestLine)
        return mapper.createObjectNode().apply {
            put("version", 2)
            put("id", request.path("id").asText())
            put("ok", true)
            put("format", format)
            put("sceneRevision", sceneRevisionOverride ?: request.path("sceneRevision").asLong())
            put("requestRevision", requestRevisionOverride ?: request.path("revision").asLong())
            put("cameraOnly", !request.has("scene"))
            put("width", widthOverride ?: request.path("width").asInt())
            put("height", heightOverride ?: request.path("height").asInt())
            put("byteLength", byteLength)
            put("sha256", shaOverride ?: sha256Hex(payload))
        }.toString()
    }

    private fun v2FrameResponse(
        id: String,
        payload: ByteArray,
        width: Int = 8,
        height: Int = 6,
        sceneRevision: Long,
        requestRevision: Long,
        format: String = "rawRgba8",
        byteLength: Int = payload.size,
        shaOverride: String? = null,
    ): List<ServerOutput> {
        val header = mapper.createObjectNode().apply {
            put("version", 2)
            put("id", id)
            put("ok", true)
            put("format", format)
            put("sceneRevision", sceneRevision)
            put("requestRevision", requestRevision)
            put("cameraOnly", false)
            put("width", width)
            put("height", height)
            put("byteLength", byteLength)
            put("sha256", shaOverride ?: sha256Hex(payload))
        }.toString()
        return listOf(ServerOutput.Line(header), ServerOutput.Bytes(payload))
    }

    private fun v2SuccessFor(
        requestLine: String,
        payload: ByteArray? = null,
        format: String = "rawRgba8",
        widthOverride: Int? = null,
        heightOverride: Int? = null,
        sceneRevisionOverride: Long? = null,
        requestRevisionOverride: Long? = null,
        byteLengthOverride: Int? = null,
        shaOverride: String? = null,
    ): List<ServerOutput> {
        val request = mapper.readTree(requestLine)
        val width = request.path("width").asInt()
        val height = request.path("height").asInt()
        val framePayload = payload ?: rawFrame(width, height)
        val header = mapper.createObjectNode().apply {
            put("version", 2)
            put("id", request.path("id").asText())
            put("ok", true)
            put("format", format)
            put("sceneRevision", sceneRevisionOverride ?: request.path("sceneRevision").asLong())
            put("requestRevision", requestRevisionOverride ?: request.path("revision").asLong())
            put("cameraOnly", !request.has("scene"))
            put("width", widthOverride ?: width)
            put("height", heightOverride ?: height)
            put("byteLength", byteLengthOverride ?: framePayload.size)
            put("sha256", shaOverride ?: sha256Hex(framePayload))
        }.toString()
        return listOf(ServerOutput.Line(header), ServerOutput.Bytes(framePayload))
    }

    private fun cancelAck(revision: Long): String =
        mapper.createObjectNode().apply {
            put("version", 2)
            put("type", "cancelAck")
            put("revision", revision)
            put("ok", true)
        }.toString()

    private fun inlineOkResponse(
        id: String,
        pngBase64: String? = null,
        shaOverride: String? = null,
    ): String {
        val bytes = previewPngBytes(8, 6)
        val encoded = pngBase64 ?: Base64.getEncoder().encodeToString(bytes)
        val sha = shaOverride ?: sha256Hex(bytes)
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
        val sha = sha256Hex(bytes)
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

    private fun errorResponse(id: String, code: String, message: String, version: Int = 1): String =
        mapper.createObjectNode().apply {
            put("version", version)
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

    private fun waitUntil(timeoutMillis: Long = 5_000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(5)
        }
        return condition()
    }

    private companion object {
        const val DEFAULT_MAX_INLINE_PNG_BYTES = 32 * 1024 * 1024
    }
}

private sealed interface ServerOutput {
    data class Line(val text: String) : ServerOutput
    data class Bytes(val bytes: ByteArray) : ServerOutput
}

private class ByteArrayProcess(private val stdoutBytes: ByteArray) : Process() {
    override fun getOutputStream(): java.io.OutputStream = java.io.OutputStream.nullOutputStream()
    override fun getInputStream(): java.io.InputStream = java.io.ByteArrayInputStream(stdoutBytes)
    override fun getErrorStream(): java.io.InputStream = java.io.ByteArrayInputStream(ByteArray(0))
    override fun waitFor(): Int = 0
    override fun exitValue(): Int = 0
    override fun destroy() = Unit
    override fun isAlive(): Boolean = false
}

private class FakeSessionTransport(
    private val onRequest: (String) -> List<ServerOutput>,
    private val eof: Boolean = false,
) : PreviewSessionTransport {

    private val writeLock = Any()
    private val writtenLines = CopyOnWriteArrayList<String>()
    val written: List<String> get() = writtenLines.toList()

    private val lock = ReentrantLock()
    private val hasData = lock.newCondition()
    private val chunks = ArrayDeque<ByteArray>()
    private var headOffset = 0
    private var available = 0
    private val lineBuffer = ByteArrayOutputStream()

    @Volatile
    var closed: Boolean = false
        private set

    @Volatile
    var killed: Boolean = false
        private set

    @Volatile
    private var alive: Boolean = true

    override fun writeLine(line: String) {
        synchronized(writeLock) {
            writtenLines += line
            val outputs = onRequest(line)
            for (output in outputs) {
                when (output) {
                    is ServerOutput.Line -> append((output.text + "\n").toByteArray(Charsets.UTF_8))
                    is ServerOutput.Bytes -> append(output.bytes)
                }
            }
        }
    }

    private fun append(bytes: ByteArray) {
        if (bytes.isEmpty()) return
        lock.lock()
        try {
            chunks.addLast(bytes)
            available += bytes.size
            hasData.signalAll()
        } finally {
            lock.unlock()
        }
    }

    override fun readLine(timeoutMillis: Long): String? {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        lock.lock()
        try {
            while (true) {
                while (available > 0) {
                    val chunk = chunks.peekFirst() ?: break
                    var newlineIndex = -1
                    var index = headOffset
                    while (index < chunk.size) {
                        if (chunk[index] == '\n'.code.toByte()) {
                            newlineIndex = index
                            break
                        }
                        index += 1
                    }
                    if (newlineIndex >= 0) {
                        val textBytes = newlineIndex - headOffset
                        if (textBytes > 0) lineBuffer.write(chunk, headOffset, textBytes)
                        available -= textBytes + 1
                        headOffset = newlineIndex + 1
                        if (headOffset >= chunk.size) {
                            chunks.removeFirst()
                            headOffset = 0
                        }
                        val bytes = lineBuffer.toByteArray()
                        lineBuffer.reset()
                        var length = bytes.size
                        if (length > 0 && bytes[length - 1] == '\r'.code.toByte()) length -= 1
                        return String(bytes, 0, length, Charsets.UTF_8)
                    }
                    val remainingBytes = chunk.size - headOffset
                    if (remainingBytes > 0) lineBuffer.write(chunk, headOffset, remainingBytes)
                    available -= remainingBytes
                    chunks.removeFirst()
                    headOffset = 0
                }
                if (eof) {
                    if (lineBuffer.size() > 0) {
                        val bytes = lineBuffer.toByteArray()
                        lineBuffer.reset()
                        var length = bytes.size
                        if (length > 0 && bytes[length - 1] == '\r'.code.toByte()) length -= 1
                        return String(bytes, 0, length, Charsets.UTF_8)
                    }
                    return null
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
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        lock.lock()
        try {
            check(lineBuffer.size() == 0) { "cannot read raw bytes with a partial line buffered" }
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
