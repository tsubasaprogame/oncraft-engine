package org.oncraft.editor.preview

import kotlin.test.Test
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.condition.EnabledIfSystemProperty
import org.oncraft.core.errors.Result

/**
 * Opt-in integration check for the real Rust preview binary.
 *
 * Enable with `-Doncraft.preview.integration=true`; the test is also skipped
 * when no `oncraft-scene-preview` binary is on disk. Normal unit runs never
 * spawn a process or touch a GPU.
 */
@EnabledIfSystemProperty(named = "oncraft.preview.integration", matches = "true")
class ScenePreviewIntegrationTest {

    @Test
    fun `real preview binary renders the bundled scene`() {
        val binary = PreviewBinaryResolver.resolve()
        assumeTrue(binary != null, "oncraft-scene-preview binary is not present")

        val document = bundledTestDocument()
        val result = ProcessScenePreviewRenderer(
            binaryPath = binary,
            timeoutMillis = 60_000,
        ).render(document, PreviewCamera.DEFAULT, 320, 200)

        assertTrue(
            result is Result.Success,
            "real preview failed: ${(result as? Result.Failure)?.error?.message}",
        )
        val image = (result as Result.Success).value
        assertTrue(image.width > 0 && image.height > 0)
    }
}
