package org.oncraft.ui.desktop.uitest

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import org.junit.jupiter.api.Test

@OptIn(ExperimentalTestApi::class)
class ShipScreenShieldUiTest {

    @Test
    fun `shield is shown as percent rather than hit points`() = uiTest {
        setContent { ShipScreenTestHost() }

        onNodeWithText("Щит").assertExists()
        onNodeWithText("35 %").assertExists()
        onNodeWithText("100 / 100").assertDoesNotExist()
        onNodeWithText("200 / 200").assertExists()
    }
}
