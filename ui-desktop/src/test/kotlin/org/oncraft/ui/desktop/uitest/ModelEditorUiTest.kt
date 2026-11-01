package org.oncraft.ui.desktop.uitest

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runSkikoComposeUiTest
import org.junit.jupiter.api.Test
import org.oncraft.ui.desktop.sandbox.ModelEditorScreen

/**
 * Редактор каркасов: дымовые проверки окна.
 *
 * ## Почему не клик-тесты по видам
 *
 * Клик по `Canvas` требует реального `boundsInRoot` и `waitForIdle` — это
 * работает (см. `ShipScreenHullUiTest`), но привязывает тест к раскладке
 * четырёх панелей и делает его хрупким. Математика клика проверена
 * в `ModelEditorLogicTest` напрямую: `screenToModel` / `pickVertex` /
 * `addEdge`. Здесь важно, что окно **собирается** и панели на месте.
 */
@OptIn(ExperimentalTestApi::class)
class ModelEditorUiTest {

    @Test
    fun `editor renders all four views`() = runSkikoComposeUiTest {
        setContent { ModelEditorScreen(animateSpin = false) }

        onNodeWithText("FRONT").assertExists()
        onNodeWithText("SIDE").assertExists()
        onNodeWithText("TOP").assertExists()
        onNodeWithText("MODEL EDITOR").assertExists()
    }

    @Test
    fun `editor starts empty and shows counters`() = runSkikoComposeUiTest {
        setContent { ModelEditorScreen(animateSpin = false) }

        onNodeWithText("вершин: 0 · рёбер: 0").assertExists()
        onNodeWithText("ничего не выбрано").assertExists()
    }

    @Test
    fun `add point by numbers increases vertex count`() = runSkikoComposeUiTest {
        setContent { ModelEditorScreen(animateSpin = false) }

        onNodeWithText("Добавить по числам").performClick()
        waitForIdle()
        onNodeWithText("вершин: 1 · рёбер: 0").assertExists()
    }
}
