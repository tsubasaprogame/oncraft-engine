package org.oncraft.ui.desktop.uitest

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Test
import org.oncraft.entity.model.SlotType
import org.oncraft.ui.desktop.theme.HologramIcon
import org.oncraft.ui.desktop.theme.OnCraftTheme

/**
 * Детали чертежа (сетка, узлы, размерные линии) реально доходят до канваса.
 *
 * Проверяется на пикселях, а не на числах: обвязка — это рисование,
 * и единственный способ убедиться, что она не пустая — посчитать
 * освещённые пиксели. Мерцание делает абсолютные яркости нестабильными,
 * поэтому считаем **относительно медианы кадра**.
 */
@OptIn(ExperimentalTestApi::class)
class BlueprintDetailsUiTest {

    /** Пиксели заметно светлее типичного фона кадра. */
    private fun litPixels(hovered: Boolean): Int {
        var lit = 0
        uiTest {
            setContent {
                OnCraftTheme {
                    Box(Modifier.size(120.dp)) {
                        HologramIcon(
                            type = SlotType.WEAPON,
                            hovered = hovered,
                            iconSize = 112.dp,
                            modifier = Modifier.testTag("holo"),
                        )
                    }
                }
            }
            val image = onNodeWithTag("holo").captureToImage()
            val px = IntArray(image.width * image.height)
            image.readPixels(px)
            val sums = px.map { p -> ((p shr 16) and 0xFF) + ((p shr 8) and 0xFF) + (p and 0xFF) }.sorted()
            val median = sums[sums.size / 2]
            lit = sums.count { it > median + 40 }
        }
        return lit
    }

    @Test
    fun `blueprint grid and dots are painted in idle state`() {
        // Только сетка + каркас + узлы. Порог скромный: сетка прозрачная (5%),
        // её пиксели едва отличимы от фона и в счёт почти не идут.
        val lit = litPixels(hovered = false)
        check(lit > 150) { "Обвязка чертежа почти не видна: $lit пикселей" }
    }

    @Test
    fun `hover adds dimension lines on top`() {
        val idle = litPixels(hovered = false)
        val active = litPixels(hovered = true)
        // Наведение добавляет размерные линии, осевые и свечение — света
        // строго больше. Обратное означало бы, что ветка не выполняется.
        check(active > idle) { "Наведение не добавляет деталей: idle=$idle active=$active" }
    }

    @Test
    fun `details do not swallow the whole cell`() {
        val lit = litPixels(hovered = true)
        val total = 112 * 112
        // Сетка с шагом 10px + каркас + размерные — это не более половины
        // кадра. Больше значит заливка вместо линий.
        check(lit < total / 2) { "Обвязка залила слот: $lit из $total" }
    }
}
