package org.oncraft.editor.preview

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir
import org.oncraft.core.errors.Result
import org.oncraft.scene.model.SceneDocument
import org.oncraft.scene.model.SceneDocumentService

class ProcessScenePreviewRendererTest {

    @TempDir
    lateinit var temp: Path

    private val document: SceneDocument = SceneDocument(id = "test-scene", name = "Test Scene")
    private val binary: Path get() = writeBinary(temp.resolve("oncraft-scene-preview.exe"))
    private val outputDirectory: Path get() = Files.createDirectories(temp.resolve("preview"))

    private fun renderer(
        launcher: PreviewProcessLauncher,
        timeoutMillis: Long = 1_000L,
        output: Path = outputDirectory,
    ) = ProcessScenePreviewRenderer(
        binaryPath = binary,
        timeoutMillis = timeoutMillis,
        launcher = launcher,
        tempDirectory = output,
        resolveBinary = { binary },
        describeBinary = { "explicit: $binary" },
    )

    @Test
    fun `canonical scene JSON is piped to stdin with the frozen argument list`() {
        val launcher = FakePreviewLauncher { command ->
            val output = Path.of(command[command.indexOf("--out") + 1])
            Files.write(output, previewPngBytes(16, 9))
            FakeProcess(exitCode = 0)
        }
        val camera = PreviewCamera(
            target = org.oncraft.scene.model.SceneVector3(1.0, 2.0, 3.0),
            distance = 42f,
            yawDeg = -30f,
            pitchDeg = 10f,
        )

        val result = renderer(launcher).render(document, camera, 320, 180)

        assertTrue(result.isSuccess())
        assertEquals(16, result.getOrThrow().width)
        assertEquals(9, result.getOrThrow().height)

        val command = launcher.commands.single()
        assertEquals(binary.toString(), command[0])
        assertEquals("-", command[command.indexOf("--scene") + 1])
        assertEquals("320", command[command.indexOf("--width") + 1])
        assertEquals("180", command[command.indexOf("--height") + 1])
        assertEquals(
            "1.000,2.000,3.000,-30.000,10.000",
            command[command.indexOf("--camera") + 1],
        )

        val expectedStdin = SceneDocumentService().encode(document).toByteArray(Charsets.UTF_8)
        assertTrue(
            launcher.processes.single().stdinBytes.contentEquals(expectedStdin),
            "stdin must be the canonical encoded document",
        )
    }

    @Test
    fun `temp png is deleted after a successful render`() {
        val output = outputDirectory
        val launcher = FakePreviewLauncher { command ->
            Files.write(Path.of(command[command.indexOf("--out") + 1]), previewPngBytes())
            FakeProcess()
        }

        assertTrue(renderer(launcher, output = output).render(document, PreviewCamera.DEFAULT, 64, 64).isSuccess())
        assertEquals(emptyList(), Files.list(output).use { it.toList() })
    }

    @Test
    fun `missing binary does not launch a process`() {
        val missing = temp.resolve("missing.exe")
        val launcher = FakePreviewLauncher { error("launcher must not run") }
        val renderer = ProcessScenePreviewRenderer(
            binaryPath = missing,
            launcher = launcher,
            tempDirectory = outputDirectory,
            resolveBinary = { missing },
            describeBinary = { "explicit: $missing" },
        )

        val result = renderer.render(document, PreviewCamera.DEFAULT, 64, 64)

        assertEquals(PreviewErrorKind.BINARY_MISSING, failureKind(result))
        assertTrue(result.failureText().contains(missing.toString()))
        assertEquals(0, launcher.commands.size)
        assertEquals(emptyList(), Files.list(outputDirectory).use { it.toList() })
    }

    @Test
    fun `timeout destroys the process and cleans the temp png`() {
        val output = outputDirectory
        val launcher = FakePreviewLauncher { FakeProcess(completes = false) }

        val result = renderer(launcher, timeoutMillis = 50, output = output)
            .render(document, PreviewCamera.DEFAULT, 64, 64)

        assertEquals(PreviewErrorKind.TIMEOUT, failureKind(result))
        assertTrue(result.failureText().contains("timed out"))
        assertTrue(launcher.processes.single().destroyed)
        assertEquals(emptyList(), Files.list(output).use { it.toList() })
    }

    @Test
    fun `exit codes map to usage scene render and process failures with stderr`() {
        val cases = listOf(
            2 to PreviewErrorKind.USAGE,
            3 to PreviewErrorKind.SCENE,
            4 to PreviewErrorKind.RENDER_IO,
            9 to PreviewErrorKind.PROCESS,
        )
        for ((exitCode, kind) in cases) {
            val launcher = FakePreviewLauncher {
                FakeProcess(exitCode = exitCode, stderrText = "stderr-$exitCode")
            }
            val result = renderer(launcher).render(document, PreviewCamera.DEFAULT, 32, 32)

            assertEquals(kind, failureKind(result), "exit $exitCode")
            val message = result.failureText()
            assertTrue(message.contains("exit $exitCode"), message)
            assertTrue(message.contains("stderr-$exitCode"), message)
        }
    }

    @Test
    fun `success without a png is a render io failure`() {
        val launcher = FakePreviewLauncher { FakeProcess(exitCode = 0) }

        val result = renderer(launcher).render(document, PreviewCamera.DEFAULT, 32, 32)

        assertEquals(PreviewErrorKind.RENDER_IO, failureKind(result))
        assertTrue(result.failureText().contains("no PNG"))
    }

    @Test
    fun `invalid png maps to a decode failure`() {
        val launcher = FakePreviewLauncher { command ->
            Files.write(Path.of(command[command.indexOf("--out") + 1]), "not a png".toByteArray())
            FakeProcess(exitCode = 0)
        }

        val result = renderer(launcher).render(document, PreviewCamera.DEFAULT, 32, 32)

        assertEquals(PreviewErrorKind.DECODE, failureKind(result))
    }

    @Test
    fun `cancelActive kills the in-flight process and reports cancellation`() {
        val gate = CountDownLatch(1)
        val process = FakeProcess(gate = gate, onDestroy = { gate.countDown() })
        val launcher = FakePreviewLauncher { process }
        val renderer = renderer(launcher, timeoutMillis = 10_000)
        val result = AtomicReference<Result<PreviewImage>?>()

        val worker = thread {
            result.set(renderer.render(document, PreviewCamera.DEFAULT, 32, 32))
        }
        try {
            assertTrue(
                waitUntil { launcher.processes.isNotEmpty() },
                "process must be launched before cancelling",
            )
            renderer.cancelActive()
        } finally {
            worker.join(5_000)
        }

        assertFalse(worker.isAlive, "renderer must return after cancellation")
        assertTrue(process.destroyed)
        assertEquals(PreviewErrorKind.CANCELLED, failureKind(result.get()!!))
        assertEquals(emptyList(), Files.list(outputDirectory).use { it.toList() })
    }

    @Test
    fun `non positive size is rejected before creating a process`() {
        val launcher = FakePreviewLauncher { error("launcher must not run") }
        val result = renderer(launcher).render(document, PreviewCamera.DEFAULT, 0, 64)

        assertEquals(PreviewErrorKind.INVALID_REQUEST, failureKind(result))
        assertEquals(0, launcher.commands.size)
    }

    private fun failureKind(result: Result<PreviewImage>): PreviewErrorKind =
        ((result as Result.Failure).error as PreviewException).kind

    private fun Result<PreviewImage>.failureText(): String =
        ((this as Result.Failure).error as PreviewException).message.orEmpty()

    private fun waitUntil(timeoutMillis: Long = 5_000, condition: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return true
            Thread.sleep(5)
        }
        return condition()
    }
}
