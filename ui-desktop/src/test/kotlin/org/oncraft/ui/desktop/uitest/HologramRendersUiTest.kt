package org.oncraft.ui.desktop.uitest

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Test
import org.oncraft.entity.model.SlotType
import org.oncraft.ui.desktop.theme.HologramIcon
import org.oncraft.ui.desktop.theme.ItemSlot
import org.oncraft.ui.desktop.theme.OnCraftTheme

/**
 * TD-211: голограмма действительно рисует линии, а не одну точку.
 *
 * ## Дефект, который ловит этот тест
 *
 * `buildBlueprint` строит `Path` в долях 0..1, а `drawPath` рисует их как
 * пиксели. Без `scale(...)` весь чертёж — 1×1 px в левом верхнем углу:
 * слот выглядел пустым, а в углу была точка. Компиляция и тесты на форму
 * пути при этом зелёные — проверять надо **пиксели**.
 */
@OptIn(ExperimentalTestApi::class)
class HologramRendersUiTest {

    /** Сколько ненулевых пикселей в кадре: пустой Canvas даёт ноль. */
    private fun litPixels(): Int {
        var lit = 0
        uiTest {
            setContent {
                OnCraftTheme {
                    Box(Modifier.size(96.dp)) {
                        HologramIcon(type = SlotType.WEAPON, iconSize = 96.dp)
                    }
                }
            }
            val image = onRoot().captureToImage()
            val pixels = IntArray(image.width * image.height)
            image.readPixels(pixels)
            // Считаем всё, что заметно светлее фона панели (0xFF0C1524).
            lit = pixels.count { px ->
                val r = (px shr 16) and 0xFF
                val g = (px shr 8) and 0xFF
                val b = px and 0xFF
                r + g + b > 120
            }
        }
        return lit
    }

    @Test
    fun `hologram paints a meaningful area, not a single pixel`() {
        val lit = litPixels()
        // Линия 1.5dp на 96dp-канвасе по трём путям даёт сотни пикселей.
        // Порог 200 отделяет «точку в углу» от силуэта.
        check(lit > 200) { "Голограмма почти не рисуется: $lit освещённых пикселей" }
    }

    @Test
    fun `blueprint is spread across the cell, not stuck in the corner`() = uiTest {
        setContent {
            OnCraftTheme {
                Box(Modifier.size(96.dp)) {
                    HologramIcon(
                        type = SlotType.HULL,
                        iconSize = 96.dp,
                        modifier = Modifier.testTag("holo"),
                    )
                }
            }
        }
        // Захватываем узел иконки, а не корень: onRoot() отдаёт всё окно
        // (1024x768), и голограмма становится точкой в его углу.
        val image = onNodeWithTag("holo").captureToImage()
        val pixels = IntArray(image.width * image.height)
        image.readPixels(pixels)

        fun brightAt(x: Int, y: Int): Boolean {
            val px = pixels[y * image.width + x]
            return ((px shr 16) and 0xFF) + ((px shr 8) and 0xFF) + (px and 0xFF) > 120
        }

        val rightZone = (0 until image.height).map { y ->
            (image.width * 3 / 5 until image.width).count { x -> brightAt(x, y) }
        }.sum()
        check(rightZone > 10) { "canvas=${image.width}x${image.height} rightZone=$rightZone" }
    }

    @Test
    fun `slot accepts icon lambda with hover flag`() = uiTest {
        setContent {
            OnCraftTheme {
                Box(Modifier.size(96.dp)) {
                    ItemSlot(
                        icon = { hovered -> HologramIcon(type = SlotType.ENGINE, hovered = hovered, iconSize = 44.dp) },
                        label = "ENG1",
                        semanticKey = "engine_mk1",
                    )
                }
            }
        }
        onNodeWithContentDescription("item:engine_mk1:ok").assertExists()
    }
}
