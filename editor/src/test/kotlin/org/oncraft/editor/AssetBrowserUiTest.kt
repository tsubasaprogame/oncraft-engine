package org.oncraft.editor

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.jupiter.api.Test
import org.oncraft.editor.ui.EditorApp

@OptIn(ExperimentalTestApi::class)
class AssetBrowserUiTest {

    @Test
    fun `clicking an asset selects it in the read-only browser`() = editorUiTest {
        setContent { EditorApp() }

        onNodeWithTag("asset:terrain_grass_albedo").performClick().assertIsSelected()

        onNodeWithTag("asset-selection").assertTextEquals("selected: terrain_grass_albedo.png")
    }

    @Test
    fun `asset category filter narrows the catalog`() = editorUiTest {
        setContent { EditorApp() }

        onNodeWithContentDescription("asset-filter:Normals").performClick()

        onNodeWithTag("asset:grass_normal").assertExists()
        onNodeWithTag("asset:terrain_grass_albedo").assertDoesNotExist()
    }

    @Test
    fun `console clear removes demo lines`() = editorUiTest {
        setContent { EditorApp() }

        onNodeWithText("render bridge offline — viewport shows a static preview").assertExists()
        onNodeWithContentDescription("clear console").performClick()

        onNodeWithText("Console cleared — no engine logs attached").assertExists()
    }
}
