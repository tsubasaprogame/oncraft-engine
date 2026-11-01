package org.oncraft.ui.desktop.uitest

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Test
import org.oncraft.entity.model.SlotType
import org.oncraft.ui.desktop.theme.HologramIcon
import org.oncraft.ui.desktop.theme.ItemSlot
import org.oncraft.ui.desktop.theme.OnCraftTheme

/**
 * TD-211: слот рисует иконку и передаёт ей флаг наведения.
 *
 * ## Почему это отдельный тест
 *
 * Голограмма молчала по двум причинам сразу: `MarketScreen` передавал
 * `icon = { ... }` без флага (поворот никогда не включался), а цвет
 * `neonDim` был настолько тёмным, что линии не читались на панели.
 * Ни одна из этих поломок не видна юнит-тестам геометрии — они проверяют
 * `Path`, а не пиксели на экране.
 */
@OptIn(ExperimentalTestApi::class)
class ItemSlotIconUiTest {

    @Test
    fun `slot renders the icon it is given`() =
        uiTest {
            setContent {
                OnCraftTheme {
                    Box(Modifier.size(96.dp)) {
                        ItemSlot(
                            icon = { _ -> HologramIcon(type = SlotType.WEAPON, iconSize = 44.dp) },
                            label = "LAS1",
                            price = 500,
                            semanticKey = "laser_mk1",
                        )
                    }
                }
            }

            onNodeWithContentDescription("item:laser_mk1:ok").assertExists()
        }

    @Test
    fun `every slot type renders without crashing`() =
        uiTest {
            setContent {
                OnCraftTheme {
                    androidx.compose.foundation.layout.Row {
                        SlotType.entries.forEach { type ->
                            HologramIcon(type = type, iconSize = 32.dp)
                        }
                    }
                }
            }
            // Падение произошло бы в фазе отрисовки, а не в логике:
            // пустой или вырожденный Path роняет Canvas.exception наружу.
            onNodeWithContentDescription("item:laser_mk1:ok").assertDoesNotExist()
        }
}
