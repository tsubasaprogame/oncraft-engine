package org.oncraft.editor

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.jupiter.api.Test
import org.oncraft.editor.data.EditorConnectionState
import org.oncraft.editor.data.EditorSceneSource
import org.oncraft.editor.data.EditorSourceEvent
import org.oncraft.editor.data.EditorSourceMode
import org.oncraft.editor.data.EditorSourceState
import org.oncraft.editor.data.EditorSourceStatus
import org.oncraft.editor.data.SceneDocumentEditorSource
import org.oncraft.editor.data.SceneDocumentMapper
import org.oncraft.editor.model.EditorScene
import org.oncraft.editor.ui.EditorApp
import org.oncraft.scene.model.SceneDocumentService
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class SceneSourceUiTest {

    private val document = SceneDocumentService()
        .load(
            SceneDocumentEditorSource.defaultScenePath()
                ?: error("bundled scene resource is not on the test classpath"),
        )
        .getOrThrow()

    private val scene: EditorScene = SceneDocumentMapper().map(
        document,
        "scenes/verdant-basin.scene.json",
    )

    private val connected = EditorSourceStatus(
        mode = EditorSourceMode.SCENE,
        connection = EditorConnectionState.CONNECTED,
        detail = "scene verdant-basin · ${document.entities.size} entities · read-only",
    )

    @Test
    fun `scene mode shows badge tree selection and real document values`() = editorUiTest {
        setContent {
            EditorApp(
                sceneSource = StubSceneSource(scene, connected),
                initialMode = EditorSourceMode.SCENE,
            )
        }
        waitForIdle()

        assertTrue(
            onAllNodesWithText("SCENE · READ-ONLY").fetchSemanticsNodes().isNotEmpty(),
            "scene badge must be visible",
        )
        assertTrue(
            onAllNodesWithText("Scene document", substring = true).fetchSemanticsNodes().isNotEmpty(),
            "the scene document is named in the shell",
        )
        onNodeWithText("versioned scene document — unavailable values render as —").assertExists()
        onNodeWithTag("tree-node:water").performClick()
        onNodeWithTag("entity-name").assertTextEquals("Water")
        onNodeWithText("waterLevel").assertExists()
        assertTrue(
            onAllNodesWithText("24.5 m").fetchSemanticsNodes().isNotEmpty(),
            "the inspector must show the water level from the document",
        )
        onNodeWithText("Read-only scene document").assertExists()
    }

    @Test
    fun `real scene source loads the bundled document into the shell`() = editorUiTest {
        val source = SceneDocumentEditorSource()
        setContent {
            EditorApp(sceneSource = source, initialMode = EditorSourceMode.SCENE)
        }

        waitUntil(timeoutMillis = 10_000) {
            onAllNodesWithText("SCENE · READ-ONLY").fetchSemanticsNodes().isNotEmpty() &&
                onAllNodesWithTag("tree-node:water").fetchSemanticsNodes().isNotEmpty()
        }

        onNodeWithTag("tree-node:water").performClick()
        onNodeWithTag("entity-name").assertTextEquals("Water")
        assertTrue(
            onAllNodesWithText("24.5 m").fetchSemanticsNodes().isNotEmpty(),
            "the real bundled document value must reach the inspector",
        )
    }

    @Test
    fun `unknown scene fields still render as em dash`() = editorUiTest {
        setContent {
            EditorApp(
                sceneSource = StubSceneSource(scene, connected),
                initialMode = EditorSourceMode.SCENE,
            )
        }
        waitForIdle()

        onNodeWithTag("tree-node:terrain").performClick()

        onNodeWithText("1,600 m").assertDoesNotExist()
        onNodeWithText("12.4k tris").assertDoesNotExist()
        val dashes = onAllNodesWithText("—").fetchSemanticsNodes()
        assertTrue(dashes.size >= 3, "unknown scene values must render as em dashes, found ${dashes.size}")
    }

    @Test
    fun `three-way switch opens scene source and returns to demo`() = editorUiTest {
        setContent {
            EditorApp(sceneSource = StubSceneSource(scene, connected))
        }

        onNodeWithText("PROTOTYPE · DEMO DATA").assertExists()

        onNodeWithContentDescription("source:scene").performClick()
        waitForIdle()

        assertTrue(
            onAllNodesWithText("SCENE · READ-ONLY", substring = true).fetchSemanticsNodes().isNotEmpty(),
            "scene badge must be visible after switching sources",
        )
        onNodeWithTag("tree-node:water").assertExists()
        onNodeWithTag("tree-node:vegetation").assertExists()

        onNodeWithContentDescription("source:demo").performClick()
        waitForIdle()

        onNodeWithText("PROTOTYPE · DEMO DATA").assertExists()
    }
}

private class StubSceneSource(
    scene: EditorScene,
    status: EditorSourceStatus,
) : EditorSceneSource {
    override val mode: EditorSourceMode = EditorSourceMode.SCENE
    override val state: StateFlow<EditorSourceState> = MutableStateFlow(EditorSourceState(status, scene))
    override val events: SharedFlow<EditorSourceEvent> =
        MutableSharedFlow<EditorSourceEvent>(replay = 0, extraBufferCapacity = 8)

    override fun start() = Unit

    override fun stop() = Unit
}
