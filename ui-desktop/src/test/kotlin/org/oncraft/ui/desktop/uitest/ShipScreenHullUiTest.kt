package org.oncraft.ui.desktop.uitest

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * TD-211: экран корабля — снятие корпуса.
 *
 * ## Какой дефект ловит
 *
 * Владелец не мог снять корпус и переодеться: `installHull` создавал пустую
 * сетку и модули терялись до переносa, а `computeSlotAt` не находил корпус
 * в реестре модулей, поэтому drop на HULL-гекс не срабатывал вовсе.
 *
 * Здесь проверяется **вход в действие**: клик по HULL-гексу должен вызвать
 * `onRemoveHull`, а не молча проглотиться. И что снятие недоступно, когда
 * `canChangeHull = false` (в космосе).
 */
@OptIn(ExperimentalTestApi::class)
class ShipScreenHullUiTest {

    @Test
    fun `ship grid renders hull in the centre`() =
        uiTest {
            setContent { ShipScreenTestHost(canChangeHull = true) }

            onNodeWithText("Test Ship").assertExists()
            // Корпус отрисован и доступен в семантике.
            onNodeWithContentDescription("hull", substring = true).assertExists()
        }

    @Test
    fun `clicking hull centre calls onRemoveHull when docked`() =
        uiTest {
            var removeCalls = 0
            setContent {
                ShipScreenTestHost(
                    canChangeHull = true,
                    onRemoveHull = { removeCalls++ },
                )
            }

            // Корпус снимается ДВОЙНЫМ кликом — одиночный слишком легко
            // нажать случайно, а надетый корпус — основа всего.
            val node = onNodeWithContentDescription("hull", substring = true)
                .fetchSemanticsNode()
            val centre = Offset(
                node.boundsInRoot.left + node.boundsInRoot.width / 2f,
                node.boundsInRoot.top + node.boundsInRoot.height / 2f,
            )
            doubleClickAt(centre)

            assertEquals(
                1, removeCalls,
                "двойной клик по корпусу в доке обязан вызвать снятие — " +
                    "иначе игрок не может переодеться",
            )
        }

    @Test
    fun `single click on hull does not remove it`() =
        uiTest {
            var removeCalls = 0
            setContent {
                ShipScreenTestHost(
                    canChangeHull = true,
                    onRemoveHull = { removeCalls++ },
                )
            }

            val node = onNodeWithContentDescription("hull", substring = true)
                .fetchSemanticsNode()
            clickAt(
                Offset(
                    node.boundsInRoot.left + node.boundsInRoot.width / 2f,
                    node.boundsInRoot.top + node.boundsInRoot.height / 2f,
                )
            )

            assertEquals(
                0, removeCalls,
                "одиночный клик по центру не должен раздевать корабль",
            )
        }

    @Test
    fun `hull in inventory is clickable and installs`() =
        uiTest {
            var installed: String? = null
            setContent {
                ShipScreenTestHost(
                    canChangeHull = true,
                    onInstallHull = { installed = it },
                    spareHullId = "spare-hull",
                )
            }

            // TD-211: главный баг владельца — корпус в инвентаре
            // отображался как «прочее» без обработчика клика,
            // и надеть его было нечем.
            onNodeWithText("hull_mk2", substring = true).performClick()

            assertEquals(
                "spare-hull", installed,
                "клик по корпусу в трюме обязан вызвать установку",
            )
        }

    @Test
    fun `hull cannot be removed in flight`() =
        uiTest {
            var removeCalls = 0
            setContent {
                ShipScreenTestHost(
                    canChangeHull = false,
                    onRemoveHull = { removeCalls++ },
                )
            }

            val node = onNodeWithContentDescription("hull", substring = true)
                .fetchSemanticsNode()
            doubleClickAt(
                Offset(
                    node.boundsInRoot.left + node.boundsInRoot.width / 2f,
                    node.boundsInRoot.top + node.boundsInRoot.height / 2f,
                )
            )

            assertEquals(
                0, removeCalls,
                "в космосе корпус менять нельзя — это правило LoadoutRules",
            )
        }

    @Test
    fun `ship screen renders the hex grid`() =
        uiTest {
            setContent { ShipScreenTestHost(canChangeHull = true) }

            onNodeWithText("Test Ship").assertExists()
        }
}
