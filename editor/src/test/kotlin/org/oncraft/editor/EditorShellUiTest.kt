package org.oncraft.editor

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.jupiter.api.Test
import org.oncraft.editor.ui.EditorApp

@OptIn(ExperimentalTestApi::class)
class EditorShellUiTest {

    @Test
    fun `shell renders top bar scene tree viewport inspector and dock`() = editorUiTest {
        setContent { EditorApp() }

        onNodeWithText("Verdant Basin").assertExists()
        onNodeWithText("PROTOTYPE · DEMO DATA").assertExists()
        onNodeWithText("SCENE TREE").assertExists()
        onNodeWithText("World").assertExists()
        onNodeWithText("INSPECTOR").assertExists()
        onNodeWithText("ASSET BROWSER").assertExists()
        onNodeWithText("CONSOLE").assertExists()
        onNodeWithTag("viewport").assertExists()
    }

    @Test
    fun `scene selector navigates to another demo scene`() = editorUiTest {
        setContent { EditorApp() }

        onNodeWithTag("scene-selector").performClick()
        onNodeWithTag("scene-option:coastal-ridge").performClick()

        onNodeWithText("Coastal Ridge").assertExists()
        onNodeWithText("12 × 12 km").assertExists()
        onNodeWithText("scenes/coastal-ridge.scene").assertExists()
    }

    @Test
    fun `viewport camera tabs switch navigation mode`() = editorUiTest {
        setContent { EditorApp() }

        onNodeWithContentDescription("camera:Top").performClick().assertIsSelected()
        onNodeWithText("TOP").assertExists()
        onNodeWithContentDescription("camera:Front").performClick().assertIsSelected()
        onNodeWithText("FRONT").assertExists()
        onNodeWithContentDescription("camera:Perspective").performClick().assertIsSelected()
    }

    @Test
    fun `transport controls select play pause and stop`() = editorUiTest {
        setContent { EditorApp() }

        onNodeWithContentDescription("transport:pause").performClick().assertIsSelected()
        onNodeWithContentDescription("transport:play").assertIsNotSelected()
        onNodeWithContentDescription("transport:stop").performClick().assertIsSelected()
        onNodeWithContentDescription("transport:play").performClick().assertIsSelected()
    }

    @Test
    fun `build and cook control reports demo state`() = editorUiTest {
        setContent { EditorApp() }

        onNodeWithContentDescription("build and cook").performClick()

        onNodeWithText("Cooking… (demo)").assertExists()
    }
}
