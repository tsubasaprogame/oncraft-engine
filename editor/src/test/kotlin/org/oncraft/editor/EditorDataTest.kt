package org.oncraft.editor

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import org.junit.jupiter.api.Test
import org.oncraft.editor.data.EditorScenes
import org.oncraft.editor.model.NumberField
import org.oncraft.editor.model.formatNumber
import org.oncraft.editor.ui.EditorApp
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EditorDataTest {

    @Test
    fun `known numbers format with units and grouping`() {
        assertEquals("1,600 m", formatNumber(1600f, 0, " m"))
        assertEquals("0.015", formatNumber(0.015f, 3, ""))
        assertEquals("24.5 m", formatNumber(24.5f, 1, " m"))
        assertEquals("62 %", formatNumber(62f, 0, " %"))
    }

    @Test
    fun `unknown field formats as em dash`() {
        val field = NumberField("test", "Test", null, 0f, 1f, 0.1f, " m")
        assertEquals("—", field.format())
        assertEquals(NumberField.UNKNOWN, field.format())
    }

    @Test
    fun `demo scene values are known and labelled demo`() {
        val scene = EditorScenes.default

        assertTrue(scene.demo)
        assertEquals(1600f, scene.terrain.lodDistance.value)
        assertEquals(true, scene.terrain.lodDistance.value != null)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun `unbound live scene renders unknown values instead of demo numbers`() = editorUiTest {
        setContent {
            EditorApp(
                initialScene = EditorScenes.unboundScene,
                sceneCatalog = listOf(EditorScenes.unboundScene),
            )
        }

        onNodeWithText("LIVE · UNBOUND").assertExists()
        onNodeWithText("No scene attached").assertExists()
        onNodeWithText("1,600 m").assertDoesNotExist()
        onNodeWithText("12.4k tris").assertDoesNotExist()

        val dashes = onAllNodesWithText("—").fetchSemanticsNodes()
        assertTrue(dashes.size >= 3, "unknown values must render as em dashes, found ${dashes.size}")
    }
}
