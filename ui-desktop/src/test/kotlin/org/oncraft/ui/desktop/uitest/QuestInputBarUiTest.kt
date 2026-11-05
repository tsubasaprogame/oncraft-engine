package org.oncraft.ui.desktop.uitest

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import org.junit.jupiter.api.Test
import org.oncraft.activity.model.InputSpec
import org.oncraft.ui.desktop.QuestInputBar
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class QuestInputBarUiTest {

    @Test
    fun `text input submits normalized value`() = uiTest {
        var submitted: String? = null
        setContent {
            QuestInputBar(
                spec = InputSpec(stat = "password", prompt = "Пароль", maxLength = 12),
                onSubmit = { submitted = it },
            )
        }
        onNodeWithTag("questInput").performTextInput("  Сим-сим  ")
        onNodeWithTag("questInputSubmit").performClick()
        assertEquals("Сим-сим", submitted)
    }

    @Test
    fun `invalid numeric input cannot be submitted`() = uiTest {
        setContent {
            QuestInputBar(
                spec = InputSpec(stat = "code", prompt = "Код", numeric = true),
                onSubmit = {},
            )
        }
        onNodeWithTag("questInput").performTextInput("не число")
        onNodeWithTag("questInputSubmit").assertIsNotEnabled()
        onNodeWithText("Введите число").assertExists()
    }
}
