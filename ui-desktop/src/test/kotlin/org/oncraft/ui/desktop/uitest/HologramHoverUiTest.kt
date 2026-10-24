package org.oncraft.ui.desktop.uitest

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Test
import org.oncraft.entity.model.SlotType
import org.oncraft.ui.desktop.theme.HologramIcon
import org.oncraft.ui.desktop.theme.OnCraftTheme

/**
 * TD-211: голограмма не ломается при быстром входе/выходе курсора.
 *
 * ## Что здесь важно
 *
 * `LaunchedEffect(hovered)` отменяется при смене флага. Если в ветке
 * `else` не докрутить `Animatable` к нулю, силуэт замирает повёрнутым
 * навсегда — визуально «иконка сломалась».
 *
 * Тест не проверяет угол (его не видно в семантике) — он гарантирует,
 * что композиция с переключением флага не падает и кадр снимается.
 */
@OptIn(ExperimentalTestApi::class)
class HologramHoverUiTest {

    @Test
    fun `toggling hover does not break composition`() = uiTest {
        var hovered by mutableStateOf(false)

        setContent {
            OnCraftTheme {
                Box(Modifier.size(96.dp)) {
                    HologramIcon(
                        type = SlotType.REACTOR,
                        hovered = hovered,
                        iconSize = 88.dp,
                        modifier = Modifier.testTag("holo"),
                    )
                }
            }
        }

        onNodeWithTag("holo").assertExists()

        // Вход курсора.
        hovered = true
        waitForIdle()
        onNodeWithTag("holo").assertExists()

        // Выход раньше завершения дуги — здесь и проявлялся застрявший угол.
        hovered = false
        waitForIdle()
        onNodeWithTag("holo").assertExists()
    }

    @Test
    fun `spinning mode renders without crashing`() = uiTest {
        setContent {
            OnCraftTheme {
                Box(Modifier.size(96.dp)) {
                    HologramIcon(
                        type = SlotType.SHIELD,
                        spinning = true,
                        iconSize = 88.dp,
                        modifier = Modifier.testTag("holo"),
                    )
                }
            }
        }
        onNodeWithTag("holo").assertExists()
    }
}
