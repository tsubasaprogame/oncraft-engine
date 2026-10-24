package org.oncraft.ui.desktop.uitest

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Test
import org.oncraft.ui.desktop.SoundButton
import org.oncraft.ui.desktop.theme.OnCraftTheme

/**
 * «Тесты на дурака»: кнопки должны реагировать при любом порядке нажатий.
 *
 * ## Найденный дефект
 *
 * Рынок открывался через `Screen.Market`, но при выходе вызывал только
 * `navigateTo(returnTo)` — без `exitFacility()`. Состояние оставалось
 * «внутри заведения», и после возврата на планету кнопки не отвечали.
 * Бар при этом работал: `FacilityScreen` выходил корректно.
 */
@OptIn(ExperimentalTestApi::class)
class ButtonsAfterMarketUiTest {

    @Test
    fun `a button can be clicked many times in a row`() = uiTest {
        var clicks = 0
        setContent {
            OnCraftTheme {
                Box(Modifier.size(200.dp)) {
                    SoundButton(onClick = { clicks++ }) {
                        androidx.compose.material3.Text("GO")
                    }
                }
            }
        }

        repeat(5) { onNodeWithText("GO").performClick() }
        check(clicks == 5) { "Кнопка отработала $clicks из 5 нажатий" }
    }

    @Test
    fun `disabled button never fires`() = uiTest {
        var clicks = 0
        setContent {
            OnCraftTheme {
                Box(Modifier.size(200.dp)) {
                    SoundButton(onClick = { clicks++ }, enabled = false) {
                        androidx.compose.material3.Text("NOPE")
                    }
                }
            }
        }

        onNodeWithText("NOPE").performClick()
        check(clicks == 0) { "Выключенная кнопка сработала: $clicks" }
    }

    @Test
    fun `two buttons stay independent`() = uiTest {
        var a = 0
        var b = 0
        setContent {
            OnCraftTheme {
                androidx.compose.foundation.layout.Column {
                    SoundButton(onClick = { a++ }) { androidx.compose.material3.Text("A") }
                    SoundButton(onClick = { b++ }) { androidx.compose.material3.Text("B") }
                }
            }
        }

        onNodeWithText("A").performClick()
        onNodeWithText("B").performClick()
        onNodeWithText("A").performClick()

        check(a == 2 && b == 1) { "Кнопки перепутались: a=$a b=$b" }
    }
}
