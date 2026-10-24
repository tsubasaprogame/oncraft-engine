package org.oncraft.ui.desktop.uitest

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import org.junit.jupiter.api.Test
import org.oncraft.ui.desktop.theme.OnCraftPalettes
import org.oncraft.ui.desktop.theme.OnCraftTheme
import androidx.compose.material3.Text
import kotlin.test.assertEquals

/**
 * Тема применяется и не ломает рендер (шаг 1 дизайн-дока).
 *
 * ## Зачем этот тест
 *
 * Тема — фундамент, на котором построены ItemSlot, ItemTooltip и StatGrid.
 * Если `OnCraftTheme` не оборачивает контент или падает на эффектах
 * (scanlines рисуются в `drawWithContent`), это выяснится на первом же
 * экране — но лучше здесь.
 *
 * `effects = false` используется намеренно: scanlines рисуют линии поверх
 * пикселей, и тест на текст не должен от них зависеть.
 */
@OptIn(ExperimentalTestApi::class)
class ThemeUiTest {

    @Test
    fun `theme renders content inside its surface`() =
        uiTest {
            setContent {
                OnCraftTheme(effects = false) {
                    Text("MARKET")
                }
            }

            onNodeWithText("MARKET").assertExists()
        }

    @Test
    fun `theme renders with scanlines enabled`() =
        uiTest {
            setContent {
                OnCraftTheme(effects = true) {
                    Text("HUD")
                }
            }

            // Эффект рисуется в слое отрисовки — контент обязан быть виден.
            onNodeWithText("HUD").assertExists()
        }

    @Test
    fun `palette keeps one neon accent`() {
        val colors = OnCraftPalettes.Default

        // Неон должен быть ярким и холодным: это акцент, а не украшение.
        val r = colors.neon.red
        val g = colors.neon.green
        val b = colors.neon.blue

        assertEquals(true, b > r, "неон холодный: синего больше красного")
        assertEquals(true, g > r, "неон холодный: зелёного больше красного")
        assertEquals(true, b > 0.8f, "неон яркий")
    }
}
