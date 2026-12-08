package org.oncraft.editor

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import org.junit.jupiter.api.Test
import org.oncraft.editor.ui.EditorApp

@OptIn(ExperimentalTestApi::class)
class InspectorUiTest {

    @Test
    fun `inspector tabs switch between properties and render stats`() = editorUiTest {
        setContent { EditorApp() }

        onNodeWithText("LOD & streaming").assertExists()
        onNodeWithContentDescription("inspector-tab:Render stats").performClick()
        onNodeWithText("Frame breakdown").assertExists()
        onNodeWithText("LOD & streaming").assertDoesNotExist()

        onNodeWithContentDescription("inspector-tab:Properties").performClick()
        onNodeWithText("LOD & streaming").assertExists()
        onNodeWithText("Frame breakdown").assertDoesNotExist()
    }

    @Test
    fun `toggle changes state and increments local demo changes`() = editorUiTest {
        setContent { EditorApp() }

        onNodeWithContentDescription("switch:Normal maps")
            .performScrollTo()
            .assertIsOn()
            .performClick()
            .assertIsOff()
        onNodeWithText("Local demo changes: 1").assertExists()
    }

    @Test
    fun `slider updates its value readout`() = editorUiTest {
        setContent { EditorApp() }

        onNodeWithTag("slider:veg.density").performScrollTo()
        onNodeWithTag("slider:veg.density").performSemanticsAction(SemanticsActions.SetProgress) { set ->
            set(12f)
        }

        onNodeWithText("12 %").assertExists()
        onNodeWithText("Local demo changes: 1").assertExists()
    }

    @Test
    fun `reset restores demo values`() = editorUiTest {
        setContent { EditorApp() }

        onNodeWithContentDescription("switch:Normal maps").performScrollTo().performClick()
        onNodeWithText("Local demo changes: 1").assertExists()

        onNodeWithText("Reset demo values").performClick()

        onNodeWithText("Local demo changes: 0").assertExists()
        onNodeWithContentDescription("switch:Normal maps").performScrollTo().assertIsOn()
    }
}
