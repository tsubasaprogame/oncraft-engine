package org.oncraft.editor

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import org.junit.jupiter.api.Test
import org.oncraft.editor.ui.EditorApp

@OptIn(ExperimentalTestApi::class)
class SceneTreeUiTest {

    @Test
    fun `selecting a tree node updates the inspector selection`() = editorUiTest {
        setContent { EditorApp() }

        onNodeWithTag("tree-node:water").performClick()

        onNodeWithTag("entity-name").assertTextEquals("Water")
        onNodeWithTag("inspector-selection").assertTextEquals("Selected: Water")
    }

    @Test
    fun `tree filter narrows visible nodes`() = editorUiTest {
        setContent { EditorApp() }

        onNodeWithTag("tree-filter").performTextInput("water")

        onNodeWithTag("tree-node:water").assertExists()
        onNodeWithTag("tree-node:terrain").assertDoesNotExist()
        onNodeWithTag("tree-node:pinePatch").assertDoesNotExist()
    }

    @Test
    fun `expanded entity group exposes example entities`() = editorUiTest {
        setContent { EditorApp() }

        onNodeWithTag("tree-node:playerStart").assertExists()
        onNodeWithTag("tree-node:rockClusterA").assertExists()
        onNodeWithTag("tree-node:watchtower").assertExists()
    }
}
