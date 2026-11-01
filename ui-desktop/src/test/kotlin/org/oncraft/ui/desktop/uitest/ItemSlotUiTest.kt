package org.oncraft.ui.desktop.uitest

import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.jupiter.api.Test
import org.oncraft.entity.model.SlotType
import org.oncraft.ui.desktop.theme.HologramIcon
import org.oncraft.ui.desktop.theme.ItemSlot
import org.oncraft.ui.desktop.theme.OnCraftTheme
import kotlin.test.assertEquals

/**
 * ItemSlot и голограмма (шаг 3 дизайн-дока).
 *
 * ## Что здесь важно
 *
 * Три сценария, которые ломаются чаще всего:
 *  - заблокированная ячейка **не должна** вызывать `onClick` (иначе игрок
 *    купит корпус, на который не хватает репутации);
 *  - цена показывается только когда она есть — в инвентаре её нет;
 *  - голограмма рисуется для всех двенадцати типов слотов, включая те,
 *    что добавлены позже (TD-22: HULL, SCANNER, LOCATOR).
 *
 * Последнее особенно ценно: `buildBlueprint` содержит `when` без `else`,
 * и новый тип слота сломает сборку, а не отрисовку в проде.
 */
@OptIn(ExperimentalTestApi::class)
class ItemSlotUiTest {

    @Test
    fun `slot shows label and price`() =
        uiTest {
            setContent {
                OnCraftTheme(effects = false) {
                    ItemSlot(
                        icon = { Text("ICON") },
                        label = "LASER",
                        price = 500,
                    )
                }
            }

            onNodeWithText("LASER").assertExists()
            onNodeWithText("500").assertExists()
        }

    @Test
    fun `slot without price hides the price row`() =
        uiTest {
            setContent {
                OnCraftTheme(effects = false) {
                    ItemSlot(icon = { Text("ICON") }, label = "HOLD")
                }
            }

            onNodeWithText("HOLD").assertExists()
            // Цены нет — ищем по описанию, что слот доступен.
            onNodeWithContentDescription("item:HOLD:ok").assertExists()
        }

    @Test
    fun `click on available slot fires callback`() =
        uiTest {
            var clicks = 0
            setContent {
                OnCraftTheme(effects = false) {
                    ItemSlot(
                        icon = { Text("ICON") },
                        label = "BUY",
                        price = 100,
                        onClick = { clicks++ },
                    )
                }
            }

            onNodeWithContentDescription("item:BUY:ok").performClick()
            assertEquals(1, clicks)
        }

    @Test
    fun `click on locked slot does nothing`() =
        uiTest {
            var clicks = 0
            setContent {
                OnCraftTheme(effects = false) {
                    ItemSlot(
                        icon = { Text("ICON") },
                        label = "MK3",
                        price = 6000,
                        locked = true,
                        onClick = { clicks++ },
                    )
                }
            }

            onNodeWithContentDescription("item:MK3:blocked").performClick()
            assertEquals(0, clicks, "заблокированный слот не должен реагировать")
        }

    @Test
    fun `click on unaffordable slot does nothing`() =
        uiTest {
            var clicks = 0
            setContent {
                OnCraftTheme(effects = false) {
                    ItemSlot(
                        icon = { Text("ICON") },
                        label = "EXPENSIVE",
                        price = 9999,
                        disabled = true,
                        onClick = { clicks++ },
                    )
                }
            }

            onNodeWithContentDescription("item:EXPENSIVE:blocked").performClick()
            assertEquals(0, clicks)
        }

    @Test
    fun `hologram renders for every slot type`() =
        uiTest {
            setContent {
                OnCraftTheme(effects = false) {
                    Row {
                        SlotType.entries.forEach { type ->
                            HologramIcon(type = type, hovered = false)
                        }
                    }
                }
            }

            // `when` в buildBlueprint исчерпывающий: если бы для типа не было
            // геометрии, сборка упала бы раньше. Здесь проверяем, что рендер
            // всех 12 типов проходит без исключения в фазе отрисовки.
            onNodeWithText("").assertDoesNotExist()
        }
}
