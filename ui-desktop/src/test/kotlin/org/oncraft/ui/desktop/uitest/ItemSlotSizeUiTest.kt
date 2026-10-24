package org.oncraft.ui.desktop.uitest

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Test
import org.oncraft.entity.model.SlotType
import org.oncraft.ui.desktop.theme.HologramIcon
import org.oncraft.ui.desktop.theme.ItemSlot
import org.oncraft.ui.desktop.theme.OnCraftTheme

/**
 * TD-211: слот держит свой размер и не растягивается родителем.
 *
 * ## Дефект, который ловит этот тест
 *
 * `Modifier.size(96.dp).aspectRatio(1f)` в этом порядке отдавал приоритет
 * `aspectRatio`: ячейка растягивалась до ширины колонки сетки и занимала
 * полэкрана, выдавливая текст. Размер должен применяться последним и быть
 * жёстким.
 */
@OptIn(ExperimentalTestApi::class)
class ItemSlotSizeUiTest {

    @Test
    fun `slot keeps its declared size inside a wide parent`() = uiTest {
        setContent {
            OnCraftTheme {
                // Родитель намеренно шире слота — как колонка сетки.
                Box(Modifier.size(width = 400.dp, height = 120.dp)) {
                    ItemSlot(
                        icon = { _ -> HologramIcon(type = SlotType.WEAPON, iconSize = 44.dp) },
                        label = "LAS1",
                        price = 100,
                        semanticKey = "laser_mk1",
                        size = 96.dp,
                        modifier = Modifier.testTag("slot"),
                    )
                }
            }
        }

        val bounds = onNodeWithTag("slot").getBoundsInRoot()
        val width = bounds.right.value - bounds.left.value
        val height = bounds.bottom.value - bounds.top.value

        // Допуск 2dp на округление плотности.
        check(width <= 98f) { "Слот растянулся по ширине: ${width}dp вместо 96dp" }
        check(height <= 98f) { "Слот растянулся по высоте: ${height}dp вместо 96dp" }
    }

    @Test
    fun `label and price are rendered next to the icon`() = uiTest {
        setContent {
            OnCraftTheme {
                Box(Modifier.size(96.dp)) {
                    ItemSlot(
                        icon = { _ -> HologramIcon(type = SlotType.WEAPON, iconSize = 44.dp) },
                        label = "LAS1",
                        price = 100,
                        semanticKey = "laser_mk1",
                        size = 96.dp,
                    )
                }
            }
        }

        // Текст не должен выдавливаться голограммой: оба значения видимы.
        onNodeWithContentDescription("item:laser_mk1:ok").assertExists()
        onNodeWithText("LAS1").assertExists()
        onNodeWithText("100").assertExists()
    }
}
