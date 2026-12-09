package org.oncraft.editor

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipeLeft
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import org.oncraft.core.errors.Result
import org.oncraft.editor.data.EditorConnectionState
import org.oncraft.editor.data.EditorSceneSource
import org.oncraft.editor.data.EditorScenes
import org.oncraft.editor.data.EditorSourceEvent
import org.oncraft.editor.data.EditorSourceMode
import org.oncraft.editor.data.EditorSourceState
import org.oncraft.editor.data.EditorSourceStatus
import org.oncraft.editor.data.SceneDocumentMapper
import org.oncraft.editor.model.EditorScene
import org.oncraft.editor.preview.FakeScenePreviewRenderer
import org.oncraft.editor.preview.PreviewCamera
import org.oncraft.editor.preview.PreviewErrorKind
import org.oncraft.editor.preview.PreviewException
import org.oncraft.editor.preview.bundledTestDocument
import org.oncraft.editor.ui.EditorApp
import org.oncraft.scene.model.SceneDocument

@OptIn(ExperimentalTestApi::class)
class ScenePreviewUiTest {

    private val document: SceneDocument = bundledTestDocument()
    private val scene: EditorScene = SceneDocumentMapper().map(
        document,
        "scenes/verdant-basin.scene.json",
    )

    private val connected = EditorSourceStatus(
        mode = EditorSourceMode.SCENE,
        connection = EditorConnectionState.CONNECTED,
        detail = "scene ${document.id} · ${document.entities.size} entities · read-only",
    )

    @Test
    fun `scene mode shows the rendered image and preview status`() = editorUiTest {
        val renderer = FakeScenePreviewRenderer()
        setContent {
            EditorApp(
                sceneSource = PreviewSceneSource(scene, document, connected),
                initialMode = EditorSourceMode.SCENE,
                previewRenderer = renderer,
            )
        }

        waitUntil(timeoutMillis = 10_000) {
            onAllNodesWithText("PREVIEW READY").fetchSemanticsNodes().isNotEmpty()
        }

        onNodeWithTag("viewport-preview-image").assertExists()
        onNodeWithTag("preview-status").assertExists()
        onNodeWithTag("preview-camera").assertExists()
        onNodeWithTag("preview-error").assertDoesNotExist()
        assertTrue(renderer.calls >= 1)

        // Existing unknown-value behaviour is untouched by the preview layer.
        onNodeWithTag("tree-node:terrain").performClick()
        val dashes = onAllNodesWithText("—").fetchSemanticsNodes()
        assertTrue(dashes.size >= 3, "unknown scene values must still render as em dashes")
    }

    @Test
    fun `renderer failure shows a clear error overlay and keeps the editor usable`() = editorUiTest {
        val renderer = FakeScenePreviewRenderer {
            Result.Failure(
                PreviewException(
                    PreviewErrorKind.RENDER_IO,
                    "scene preview failed (exit 4, render/IO error): device lost",
                ),
            )
        }
        setContent {
            EditorApp(
                sceneSource = PreviewSceneSource(scene, document, connected),
                initialMode = EditorSourceMode.SCENE,
                previewRenderer = renderer,
            )
        }

        waitUntil(timeoutMillis = 10_000) {
            onAllNodesWithText("PREVIEW UNAVAILABLE").fetchSemanticsNodes().isNotEmpty()
        }

        onNodeWithTag("preview-error").assertExists()
        assertTrue(
            onAllNodesWithText("device lost", substring = true).fetchSemanticsNodes().isNotEmpty(),
            "the failure reason must be visible",
        )
        onNodeWithTag("viewport-preview-image").assertDoesNotExist()

        // The rest of the shell is not blocked by a preview failure.
        onNodeWithTag("tree-node:water").performClick()
        onNodeWithTag("entity-name-field").assertTextEquals("Water")
        assertTrue(
            onAllNodesWithText("24.5 m").fetchSemanticsNodes().isNotEmpty(),
            "inspector still reads the loaded document",
        )
    }

    @Test
    fun `drag orbits the camera and wheel zooms, each re-rendering once`() = editorUiTest {
        val renderer = FakeScenePreviewRenderer()
        setContent {
            EditorApp(
                sceneSource = PreviewSceneSource(scene, document, connected),
                initialMode = EditorSourceMode.SCENE,
                previewRenderer = renderer,
            )
        }
        waitUntil(timeoutMillis = 10_000) {
            onAllNodesWithText("PREVIEW READY").fetchSemanticsNodes().isNotEmpty()
        }
        val initial = renderer.cameras.last()

        onNodeWithTag("viewport-orbit").performTouchInput { swipeLeft() }
        waitUntil(timeoutMillis = 5_000) { renderer.calls >= 2 }
        val orbited = renderer.cameras.last()
        assertNotEquals(initial.yawDeg, orbited.yawDeg)
        assertEquals(PreviewCamera.DEFAULT.pitchDeg, orbited.pitchDeg)

        onNodeWithTag("viewport-orbit").performMouseInput {
            moveTo(center)
            scroll(1f)
        }
        waitUntil(timeoutMillis = 5_000) { renderer.calls >= 3 }
        assertNotEquals(orbited.distance, renderer.cameras.last().distance)
    }

    @Test
    fun `document edits request a fresh preview`() = editorUiTest {
        val renderer = FakeScenePreviewRenderer()
        setContent {
            EditorApp(
                sceneSource = PreviewSceneSource(scene, document, connected),
                initialMode = EditorSourceMode.SCENE,
                previewRenderer = renderer,
            )
        }
        waitUntil(timeoutMillis = 10_000) {
            onAllNodesWithText("PREVIEW READY").fetchSemanticsNodes().isNotEmpty()
        }
        val afterLoad = renderer.calls

        onNodeWithTag("tree-node:water").performClick()
        val field = onNodeWithTag("field:water.waterLevel")
        field.performScrollTo().performClick()
        field.performTextReplacement("30")
        field.performKeyInput { pressKey(Key.Enter) }

        waitUntil(timeoutMillis = 5_000) { renderer.calls > afterLoad }
        assertTrue(renderer.calls > afterLoad)
    }

    @Test
    fun `demo and live modes never spawn the preview process`() = editorUiTest {
        val renderer = FakeScenePreviewRenderer()
        setContent {
            EditorApp(
                liveSource = PreviewLiveSource(),
                previewRenderer = renderer,
            )
        }
        waitForIdle()

        onNodeWithText("PROTOTYPE · DEMO DATA").assertExists()
        assertTrue(
            onAllNodesWithText("STATIC PREVIEW").fetchSemanticsNodes().isNotEmpty(),
            "demo keeps the static terrain preview",
        )
        assertEquals(0, renderer.calls)

        onNodeWithContentDescription("source:live").performClick()
        waitForIdle()

        onNodeWithText("LIVE · CONNECTED").assertExists()
        assertTrue(
            onAllNodesWithText("STATIC PREVIEW").fetchSemanticsNodes().isNotEmpty(),
            "live keeps the existing snapshot overlay",
        )
        assertEquals(0, renderer.calls)
    }

    @Test
    fun `scene without a document reports why the preview is unavailable`() = editorUiTest {
        val renderer = FakeScenePreviewRenderer()
        setContent {
            EditorApp(
                sceneSource = PreviewSceneSource(scene, document = null, connected),
                initialMode = EditorSourceMode.SCENE,
                previewRenderer = renderer,
            )
        }
        waitForIdle()

        onNodeWithTag("preview-error").assertExists()
        assertTrue(
            onAllNodesWithText("no scene document loaded", substring = true).fetchSemanticsNodes()
                .isNotEmpty(),
        )
        assertEquals(0, renderer.calls)
    }
}

private class PreviewSceneSource(
    scene: EditorScene,
    document: SceneDocument?,
    status: EditorSourceStatus,
) : EditorSceneSource {
    override val mode: EditorSourceMode = EditorSourceMode.SCENE
    override val state: StateFlow<EditorSourceState> =
        MutableStateFlow(EditorSourceState(status, scene, document))
    override val events: SharedFlow<EditorSourceEvent> =
        MutableSharedFlow<EditorSourceEvent>(replay = 0, extraBufferCapacity = 8)

    override fun start() = Unit

    override fun stop() = Unit
}

private class PreviewLiveSource : EditorSceneSource {
    override val mode: EditorSourceMode = EditorSourceMode.LIVE
    override val state: StateFlow<EditorSourceState> = MutableStateFlow(
        EditorSourceState(
            status = EditorSourceStatus(
                mode = EditorSourceMode.LIVE,
                connection = EditorConnectionState.CONNECTED,
                detail = "connected",
            ),
            scene = EditorScenes.unboundScene,
        ),
    )
    override val events: SharedFlow<EditorSourceEvent> =
        MutableSharedFlow<EditorSourceEvent>(replay = 0, extraBufferCapacity = 8)

    override fun start() = Unit

    override fun stop() = Unit
}
