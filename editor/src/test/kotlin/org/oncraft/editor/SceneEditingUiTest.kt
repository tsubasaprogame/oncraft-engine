package org.oncraft.editor

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.withKeyDown
import java.nio.file.Files
import java.nio.file.Path
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.oncraft.editor.data.SceneDocumentEditorSource
import org.oncraft.editor.data.SceneDocumentMapper
import org.oncraft.editor.ui.EditorApp
import org.oncraft.scene.model.SceneDocumentService
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class SceneEditingUiTest {

    @TempDir
    lateinit var tempDir: Path

    private val service = SceneDocumentService()

    private fun writableSceneFile(): Path {
        val bundled = SceneDocumentEditorSource.defaultScenePath()
            ?: error("bundled scene resource is not on the test classpath")
        val document = service.load(bundled).getOrThrow()
        val path = tempDir.resolve("editable.scene.json")
        service.save(path, document).getOrThrow()
        return path
    }

    private fun ComposeUiTest.openEditableScene(path: Path) {
        setContent {
            EditorApp(
                sceneSource = SceneDocumentEditorSource(path),
                initialMode = org.oncraft.editor.data.EditorSourceMode.SCENE,
            )
        }
        waitUntil(timeoutMillis = 10_000) {
            onAllNodesWithText("SCENE · EDITABLE").fetchSemanticsNodes().isNotEmpty() &&
                onAllNodesWithTag("tree-node:water").fetchSemanticsNodes().isNotEmpty()
        }
        onNodeWithTag("tree-node:water").performClick()
    }

    @Test
    fun `edit commit undo redo dirty marker and atomic save`() = editorUiTest {
        val path = writableSceneFile()
        openEditableScene(path)

        val field = onNodeWithTag("field:water.waterLevel")
        field.performScrollTo().performClick()
        field.performTextReplacement("30")
        field.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()

        onNodeWithTag("dirty-marker").assertExists()
        onNodeWithContentDescription("save scene").assertIsEnabled()
        onNodeWithTag("field:water.waterLevel").assertTextContains("30")

        onNodeWithContentDescription("undo edit").performClick()
        waitForIdle()
        onNodeWithTag("dirty-marker").assertDoesNotExist()
        onNodeWithText("Scene edits · saved").assertExists()
        onNodeWithTag("field:water.waterLevel").assertTextContains("24.5")
        onNodeWithContentDescription("save scene").assertIsNotEnabled()

        onNodeWithContentDescription("redo edit").performClick()
        waitForIdle()
        onNodeWithTag("dirty-marker").assertExists()
        onNodeWithContentDescription("save scene").assertIsEnabled()

        onNodeWithContentDescription("save scene").performClick()
        waitForIdle()

        onNodeWithTag("dirty-marker").assertDoesNotExist()
        onNodeWithContentDescription("save scene").assertIsNotEnabled()
        val reloaded = service.load(path).getOrThrow()
        assertEquals(30.0, reloaded.entity("water")?.property("water", "waterLevel")?.number)
        assertTrue(Files.exists(path))
        assertTrue(!Files.exists(path.resolveSibling(path.fileName.toString() + ".tmp")))
    }

    @Test
    fun `ctrl z and ctrl y undo and redo scene edits`() = editorUiTest {
        openEditableScene(writableSceneFile())

        val field = onNodeWithTag("field:water.waterLevel")
        field.performScrollTo().performClick()
        field.performTextReplacement("27")
        field.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        onNodeWithTag("dirty-marker").assertExists()

        field.performKeyInput {
            withKeyDown(Key.CtrlLeft) { pressKey(Key.Z) }
        }
        waitForIdle()
        onNodeWithTag("field:water.waterLevel").assertTextContains("24.5")
        onNodeWithTag("dirty-marker").assertDoesNotExist()

        field.performKeyInput {
            withKeyDown(Key.CtrlLeft) { pressKey(Key.Y) }
        }
        waitForIdle()
        onNodeWithTag("field:water.waterLevel").assertTextContains("27")
        onNodeWithTag("dirty-marker").assertExists()
    }

    @Test
    fun `entity rename and active toggle are undoable edits`() = editorUiTest {
        openEditableScene(writableSceneFile())

        onNodeWithTag("tree-node:entities/watchtower").performClick()
        val name = onNodeWithTag("entity-name-field")
        name.performScrollTo().performClick()
        name.performTextReplacement("Lookout")
        name.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()

        assertTrue(onAllNodesWithText("Lookout").fetchSemanticsNodes().isNotEmpty())
        onNodeWithTag("dirty-marker").assertExists()

        onNodeWithTag("entity-active").performScrollTo().performClick()
        waitForIdle()
        onNodeWithTag("entity-name-field").assertTextEquals("Lookout")

        onNodeWithContentDescription("undo edit").performClick()
        waitForIdle()
        onNodeWithContentDescription("undo edit").performClick()
        waitForIdle()
        onNodeWithTag("dirty-marker").assertDoesNotExist()
        onNodeWithTag("entity-name-field").assertTextEquals("Watchtower")
    }

    @Test
    fun `bundled scene keeps save disabled with a clear reason`() = editorUiTest {
        setContent {
            EditorApp(
                sceneSource = SceneDocumentEditorSource(),
                initialMode = org.oncraft.editor.data.EditorSourceMode.SCENE,
            )
        }
        waitUntil(timeoutMillis = 10_000) {
            onAllNodesWithText("SCENE · READ-ONLY").fetchSemanticsNodes().isNotEmpty() &&
                onAllNodesWithTag("tree-node:water").fetchSemanticsNodes().isNotEmpty()
        }

        onNodeWithContentDescription("save scene").assertIsNotEnabled()
        onNodeWithText("bundled classpath scene is read-only", substring = true).assertExists()
        onNodeWithTag("dirty-marker").assertDoesNotExist()
    }

    @Test
    fun `editable scene still renders unknown values as em dash`() = editorUiTest {
        openEditableScene(writableSceneFile())

        onNodeWithText("1,600 m").assertDoesNotExist()
        val dashes = onAllNodesWithText("—").fetchSemanticsNodes()
        assertTrue(dashes.size >= 1, "unknown scene values must still render as em dashes")
    }
}

