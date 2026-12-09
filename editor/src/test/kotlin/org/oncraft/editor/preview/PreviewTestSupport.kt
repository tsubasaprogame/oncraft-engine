package org.oncraft.editor.preview

import androidx.compose.ui.graphics.ImageBitmap
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import org.oncraft.core.errors.Result
import org.oncraft.scene.model.SceneDocument

/** Builds a tiny, valid PNG entirely in memory/CPU; no GPU involved. */
fun previewPngBytes(width: Int = 4, height: Int = 3, color: Color = Color(12, 34, 56)): ByteArray {
    val image = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
    val graphics = image.createGraphics()
    try {
        graphics.color = color
        graphics.fillRect(0, 0, width, height)
    } finally {
        graphics.dispose()
    }
    val output = ByteArrayOutputStream()
    check(ImageIO.write(image, "png", output)) { "PNG encoder unavailable" }
    return output.toByteArray()
}

fun testPreviewImage(width: Int = 8, height: Int = 6): PreviewImage =
    PreviewImageDecoder.decode(previewPngBytes(width, height)).getOrThrow()

/** Records requests and returns a deterministic image (or a caller failure). */
class FakeScenePreviewRenderer(
    private val response: (PreviewCamera) -> Result<PreviewImage> = {
        Result.Success(testPreviewImage())
    },
) : ScenePreviewRenderer {

    private val requested = CopyOnWriteArrayList<PreviewCamera>()

    val cameras: List<PreviewCamera> get() = requested.toList()

    val calls: Int get() = requested.size

    override fun render(
        document: SceneDocument,
        camera: PreviewCamera,
        width: Int,
        height: Int,
    ): Result<PreviewImage> {
        requested += camera
        return response(camera)
    }
}

/**
 * Test double for [java.lang.Process]. The launcher can write the PNG output
 * before the renderer sees the exit code, so no real executable is needed.
 */
class FakeProcess(
    private val exitCode: Int = 0,
    private val stderrText: String = "",
    private val completes: Boolean = true,
    private val gate: CountDownLatch? = null,
    private val onDestroy: () -> Unit = {},
) : Process() {

    private val stdin = ByteArrayOutputStream()

    @Volatile
    var destroyed: Boolean = false
        private set

    val stdinBytes: ByteArray get() = stdin.toByteArray()

    override fun getOutputStream(): OutputStream = object : OutputStream() {
        override fun write(value: Int) {
            stdin.write(value)
        }

        override fun write(bytes: ByteArray, offset: Int, length: Int) {
            stdin.write(bytes, offset, length)
        }

        override fun flush() = Unit

        override fun close() = Unit
    }

    override fun getInputStream(): InputStream = ByteArrayInputStream(ByteArray(0))

    override fun getErrorStream(): InputStream =
        ByteArrayInputStream(stderrText.toByteArray(Charsets.UTF_8))

    override fun waitFor(): Int {
        gate?.await()
        return exitCode
    }

    override fun waitFor(timeout: Long, unit: TimeUnit): Boolean {
        if (!completes) return false
        val gateResult = gate?.await(timeout, unit) ?: true
        return gateResult
    }

    override fun exitValue(): Int = exitCode

    override fun destroy() {
        destroyed = true
        onDestroy()
    }

    override fun destroyForcibly(): Process {
        destroy()
        return this
    }

    override fun isAlive(): Boolean = false
}

class FakePreviewLauncher(
    private val respond: (List<String>) -> FakeProcess,
) : PreviewProcessLauncher {

    val commands = CopyOnWriteArrayList<List<String>>()
    val processes = CopyOnWriteArrayList<FakeProcess>()

    override fun launch(command: List<String>): Process {
        commands += command
        val process = respond(command)
        processes += process
        return process
    }

    fun outputPath(command: List<String>): Path {
        val index = command.indexOf("--out")
        return Path.of(command[index + 1])
    }
}

fun bundledTestDocument(): SceneDocument =
    org.oncraft.scene.model.SceneDocumentService()
        .load(
            org.oncraft.editor.data.SceneDocumentEditorSource.defaultScenePath()
                ?: error("bundled scene resource is not on the test classpath"),
        )
        .getOrThrow()

fun writeBinary(placeholder: Path): Path {
    Files.createDirectories(placeholder.toAbsolutePath().parent)
    Files.writeString(placeholder, "")
    return placeholder
}
