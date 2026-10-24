package org.oncraft.ui.desktop.uitest

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Test
import org.oncraft.ui.desktop.theme.ItemTooltip
import org.oncraft.ui.desktop.theme.OnCraftTheme
import org.oncraft.ui.desktop.theme.StatGroup
import org.oncraft.ui.desktop.theme.StatUi

/**
 * StatGrid и ItemTooltip (шаг 4 дизайн-дока).
 *
 * ## Что здесь главное
 *
 * Тултип открывается через `Popup` — это **отдельное окно композиции**,
 * и его содержимое ищется обычным `onNodeWithText` только если popup
 * попал в дерево. Тест ловит случай, когда popup не отрисовался вовсе
 * (например, `visible = false` по ошибке).
 *
 * Группы проверяются отдельно: сопротивления корпуса — это не «ещё три
 * стата», а отдельный блок, и если он схлопнется в общий список, связь
 * потеряется незаметно.
 */
@OptIn(ExperimentalTestApi::class)
class ItemTooltipUiTest {

    @Test
    fun `tooltip shows title subtitle and description`() =
        uiTest {
            setContent {
                OnCraftTheme(effects = false) {
                    ItemTooltip(
                        title = "Laser Mk II",
                        subtitle = "Оружие · Энергия",
                        description = "Компактный излучатель.",
                        groups = emptyList(),
                        anchor = DpOffset(0.dp, 0.dp),
                    )
                }
            }

            onNodeWithText("Laser Mk II").assertExists()
            onNodeWithText("Оружие · Энергия").assertExists()
            onNodeWithText("Компактный излучатель.").assertExists()
        }

    @Test
    fun `tooltip renders stat group with title`() =
        uiTest {
            setContent {
                OnCraftTheme(effects = false) {
                    ItemTooltip(
                        title = "Hull Mk II",
                        subtitle = "Корпус",
                        description = null,
                        groups = listOf(
                            StatGroup(
                                title = null,
                                stats = listOf(
                                    StatUi("Броня", "4"),
                                    StatUi("Слоты", "7"),
                                ),
                            ),
                            StatGroup(
                                title = "Сопротивления",
                                stats = listOf(
                                    StatUi("Энергия", "25%"),
                                    StatUi("Кинетика", "15%"),
                                    StatUi("Взрыв", "10%"),
                                ),
                            ),
                        ),
                        anchor = DpOffset(0.dp, 0.dp),
                    )
                }
            }

            onNodeWithText("Сопротивления").assertExists()
            onNodeWithText("25%").assertExists()
            onNodeWithText("15%").assertExists()
            onNodeWithText("10%").assertExists()
        }

    @Test
    fun `tooltip shows warning for blocked item`() =
        uiTest {
            setContent {
                OnCraftTheme(effects = false) {
                    ItemTooltip(
                        title = "Hull Mk III",
                        subtitle = "Корпус",
                        description = null,
                        groups = emptyList(),
                        warning = "Требуется репутация 80 (у вас 12)",
                        anchor = DpOffset(0.dp, 0.dp),
                    )
                }
            }

            onNodeWithText("Требуется репутация 80 (у вас 12)").assertExists()
        }

    @Test
    fun `hidden tooltip renders nothing`() =
        uiTest {
            setContent {
                OnCraftTheme(effects = false) {
                    ItemTooltip(
                        title = "HIDDEN",
                        subtitle = null,
                        description = null,
                        groups = emptyList(),
                        anchor = DpOffset(0.dp, 0.dp),
                        visible = false,
                    )
                }
            }

            onNodeWithText("HIDDEN").assertDoesNotExist()
        }

    @Test
    fun `stat accent overrides colour without losing the value`() =
        uiTest {
            setContent {
                OnCraftTheme(effects = false) {
                    ItemTooltip(
                        title = "Price test",
                        subtitle = null,
                        description = null,
                        groups = listOf(
                            StatGroup(
                                stats = listOf(
                                    StatUi("Цена", "6000", accent = Color.Red),
                                ),
                            ),
                        ),
                        anchor = DpOffset(0.dp, 0.dp),
                    )
                }
            }

            onNodeWithText("6000").assertExists()
        }
}
