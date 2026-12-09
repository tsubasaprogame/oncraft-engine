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
import androidx.compose.ui.test.performScrollTo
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
    fun `parameter transform and component overrides insert and are visible in the inspector`() = editorUiTest {
        openEditableScene()

        onNodeWithTag("prefab:wayfarer-outpost").performClick()

        val water = onNodeWithTag("prefab-param:waterLevel")
        water.performScrollTo().performClick()
        water.performTextReplacement("41.5")

        // Reset restores the prefab default before the real edit.
        onNodeWithTag("prefab-reset").performClick()
        waitForIdle()
        onNodeWithTag("prefab-param:waterLevel").assertTextContains("26")

        onNodeWithTag("prefab-instance-id").performTextReplacement("camp-a")
        onNodeWithTag("prefab-param:waterLevel").performScrollTo().performClick()
        onNodeWithTag("prefab-param:waterLevel").performTextReplacement("41.5")
        val positionX = onNodeWithTag("prefab-transform:position.x")
        positionX.performScrollTo().performClick()
        positionX.performTextReplacement("8")

        val exposureToggle = onNodeWithTag(
            "prefab-override:outpost/lighting/lighting/exposure:enabled",
        )
        exposureToggle.performScrollTo().performClick()
        val exposure = onNodeWithTag("prefab-override:outpost/lighting/lighting/exposure")
        exposure.performScrollTo().performClick()
        exposure.performTextReplacement("1.9")

        onNodeWithTag("prefab-insert").assertIsEnabled().performClick()
        waitForIdle()

        onNodeWithTag("dirty-marker").assertExists()
        onNodeWithTag("tree-node:camp-a/outpost").assertExists()
        onNodeWithTag("tree-node:camp-a/outpost/pool").assertExists()

        onNodeWithTag("tree-node:camp-a/outpost").performClick()
        onNodeWithTag("field:transform.position.x").performScrollTo().assertTextContains("8")

        onNodeWithTag("tree-node:camp-a/outpost/pool").performClick()
        onNodeWithTag("field:water.waterLevel").performScrollTo().assertTextContains("41.5")

        onNodeWithTag("tree-node:camp-a/outpost/lighting").performClick()
        onNodeWithTag("field:lighting.exposure").performScrollTo().assertTextContains("1.9")
    }

    @Test
    fun `invalid prefab form shows inline errors and does not insert`() = editorUiTest {
        openEditableScene()

        onNodeWithTag("prefab:wayfarer-outpost").performClick()
        onNodeWithTag("prefab-instance-id").performTextReplacement("camp-bad")
        val water = onNodeWithTag("prefab-param:waterLevel")
        water.performScrollTo().performClick()
        water.performTextReplacement("999")
        waitForIdle()

        onNodeWithTag("prefab-error:param:waterLevel").assertExists()
        onNodeWithTag("prefab-insert").assertIsNotEnabled()
        onNodeWithTag("dirty-marker").assertDoesNotExist()
        assertTrue(
            onAllNodesWithTag("tree-node:camp-bad/outpost").fetchSemanticsNodes().isEmpty(),
            "invalid prefab input must not insert an instance",
        )

        onNodeWithTag("prefab-instance-id").performTextReplacement("   ")
        waitForIdle()
        onNodeWithTag("prefab-error:instance").assertExists()
        onNodeWithTag("prefab-insert").assertIsNotEnabled()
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
