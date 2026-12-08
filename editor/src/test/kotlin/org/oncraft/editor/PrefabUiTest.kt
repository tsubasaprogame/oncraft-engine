package org.oncraft.editor

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import java.nio.file.Path
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.oncraft.editor.data.EditorSourceMode
import org.oncraft.editor.data.SceneDocumentEditorSource
import org.oncraft.editor.ui.EditorApp
import org.oncraft.scene.model.SceneDocumentService
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class PrefabUiTest {

    @TempDir
    lateinit var tempDir: Path

    private val service = SceneDocumentService()

    private fun writableSceneFile(): Path {
        val bundled = SceneDocumentEditorSource.defaultScenePath()
            ?: error("bundled scene resource is not on the test classpath")
        val document = service.load(bundled).getOrThrow()
        val path = tempDir.resolve("prefab-editable.scene.json")
        service.save(path, document).getOrThrow()
        return path
    }

    private fun ComposeUiTest.openEditableScene(
        path: Path = writableSceneFile(),
    ) {
        setContent {
            EditorApp(
                sceneSource = SceneDocumentEditorSource(path),
                initialMode = EditorSourceMode.SCENE,
            )
        }
        waitUntil(timeoutMillis = 10_000) {
            onAllNodesWithText("SCENE · EDITABLE").fetchSemanticsNodes().isNotEmpty() &&
                onAllNodesWithTag("prefab:wayfarer-outpost").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `prefab list inserts one instance and undo redo are dirty aware`() = editorUiTest {
        openEditableScene()

        onNodeWithTag("prefab-selection").assertTextContains("Wayfarer Outpost", substring = true)
        onNodeWithTag("prefab-insert").assertIsEnabled()

        onNodeWithTag("prefab:wayfarer-outpost").performClick()
        onNodeWithTag("prefab-instance-id").performTextReplacement("camp-a")
        onNodeWithTag("prefab-insert").performClick()
        waitForIdle()

        onNodeWithTag("dirty-marker").assertExists()
        onNodeWithTag("tree-node:camp-a/outpost").assertExists()
        onNodeWithTag("tree-node:camp-a/outpost/pool").assertExists()

        onNodeWithContentDescription("undo edit").performClick()
        waitForIdle()
        onNodeWithTag("tree-node:camp-a/outpost").assertDoesNotExist()
        onNodeWithTag("dirty-marker").assertDoesNotExist()

        onNodeWithContentDescription("redo edit").performClick()
        waitForIdle()
        onNodeWithTag("tree-node:camp-a/outpost").assertExists()
        onNodeWithTag("dirty-marker").assertExists()
    }

    @Test
    fun `bundled read only scene disables prefab insertion with a reason`() = editorUiTest {
        setContent {
            EditorApp(
                sceneSource = SceneDocumentEditorSource(),
                initialMode = EditorSourceMode.SCENE,
            )
        }
        waitUntil(timeoutMillis = 10_000) {
            onAllNodesWithText("SCENE · READ-ONLY").fetchSemanticsNodes().isNotEmpty() &&
                onAllNodesWithTag("prefab:wayfarer-outpost").fetchSemanticsNodes().isNotEmpty()
        }

        onNodeWithTag("prefab-insert").assertIsNotEnabled()
        onNodeWithTag("prefab-blocked-reason")
            .assertTextContains("read-only scene", substring = true)
        onNodeWithTag("dirty-marker").assertDoesNotExist()
        assertTrue(
            onAllNodesWithTag("tree-node:outpost/root").fetchSemanticsNodes().isEmpty(),
            "read-only scene must not contain an inserted prefab root",
        )
    }
}
