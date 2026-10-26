package org.oncraft.ui.desktop.uitest

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runSkikoComposeUiTest
import org.junit.jupiter.api.Test
import org.oncraft.activity.model.PanelConfig
import org.oncraft.activity.model.PanelType
import org.oncraft.ui.desktop.activity.ViewSwitcher

/**
 * ACTIVITY Фаза 4a: переключатель панелей.
 *
 * ## Почему здесь нет `waitForIdle()`
 *
 * `SoundButton` держит `animateFloatAsState` для hover-scale. В headless-сцене
 * анимация не «засыпает» мгновенно, и `waitForIdle()` уходит в ожидание, после
 * которого дерево семантики уже не содержит контента панели. Контент при этом
 * на первом кадре на месте — проверяем сразу, как в `MarketScreenUiTest`.
 *
 * ## Что проверяем
 *
 * - таб на каждую панель, контент выбранной виден;
 * - клик переключает (через `performClick` по testTag: `SoundButton` — это
 *   Material `Button`, у него есть клик-семантика);
 * - индекс вне диапазона не даёт пустой экран;
 * - пустой список панелей даёт подсказку, а не пустоту.
 */
@OptIn(ExperimentalTestApi::class)
class ViewSwitcherUiTest {

    private val panels = listOf(
        PanelConfig(type = PanelType.CHAT, id = "log", title = "Terminal"),
        PanelConfig(type = PanelType.IMAGE, id = "scene", title = "Scene"),
    )

    @Test
    fun `draws one tab per panel and shows selected content`() = runSkikoComposeUiTest() {
        setContent {
            ViewSwitcher(
                panels = panels,
                selectedTab = 0,
                onTabSelected = {},
                modifier = Modifier.fillMaxSize(),
            ) { panel ->
                Text("content:${panel.id}")
            }
        }

        onNodeWithText("Terminal").assertExists()
        onNodeWithText("Scene").assertExists()
        onNodeWithText("content:log").assertExists()
    }

    @Test
    fun `click switches panel`() = runSkikoComposeUiTest() {
        // mutableStateOf ВНЕ setContent: обычный `var` не вызовет
        // рекомпозицию, и тест увидит старый контент. Состояние должно
        // быть Compose-state, как в реальном экране.
        val selected = mutableStateOf(0)
        setContent {
            androidx.compose.foundation.layout.Box(
                Modifier.fillMaxSize()
            ) {
                ViewSwitcher(
                    panels = panels,
                    selectedTab = selected.value,
                    onTabSelected = { selected.value = it },
                    modifier = Modifier.fillMaxSize(),
                ) { panel ->
                    Text("content:${panel.id}")
                }
            }
        }

        // Клик по ТЕКСТУ таба: `performClick()` по тегу на обёртке не доходит
        // до обработчика Material Button, а текст — его семантический потомок.
        onNodeWithText("Scene").performClick()

        onNodeWithText("content:scene").assertExists()
    }

    @Test
    fun `out of range index falls back to first panel`() = runSkikoComposeUiTest() {
        setContent {
            ViewSwitcher(
                panels = panels,
                selectedTab = 99,
                onTabSelected = {},
                modifier = Modifier.fillMaxSize(),
            ) { panel ->
                Text("content:${panel.id}")
            }
        }

        // `content(panels[99])` бросил бы IndexOutOfBounds — отсутствие
        // исключения и наличие контента первой панели и есть проверка зажима.
        onNodeWithText("content:log").assertExists()
    }

    @Test
    fun `empty panel list shows hint instead of blank`() = runSkikoComposeUiTest() {
        setContent {
            ViewSwitcher(
                panels = emptyList(),
                selectedTab = 0,
                onTabSelected = {},
            ) { }
        }

        onNodeWithText("Нет панелей").assertExists()
    }
}
