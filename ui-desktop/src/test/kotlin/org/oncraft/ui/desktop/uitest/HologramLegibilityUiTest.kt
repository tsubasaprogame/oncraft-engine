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
 * TD-211: контур голограммы читаем, а не сливается в пятно.
 *
 * ## Дефект, который ловит этот тест
 *
 * `Stroke(1.5.dp)` объявлялся **внутри** `scale(...)`. Масштаб умножал
 * толщину штриха, и на малом канвасе линия превращалась в размазанную
 * полосу — сложный силуэт (ствол, сопло) читался как прямоугольник.
 * Толщина должна компенсироваться делением на коэффициент масштаба.
 */
@OptIn(ExperimentalTestApi::class)
class HologramLegibilityUiTest {

    private fun litPixels(type: SlotType): Int {
        var lit = 0
        uiTest {
            setContent {
                OnCraftTheme {
                    Box(Modifier.size(120.dp)) {
                        HologramIcon(type = type, iconSize = 96.dp, modifier = Modifier.testTag("holo"))
                    }
                }
            }
            val image = onNodeWithTag("holo").captureToImage()
            val px = IntArray(image.width * image.height)
            image.readPixels(px)
            // Диагностика: разные пороги, чтобы понять реальный фон кадра.
            val sorted = px.map { p -> ((p shr 16) and 0xFF) + ((p shr 8) and 0xFF) + (p and 0xFF) }.sorted()
            val median = sorted[sorted.size / 2]
            val max = sorted.last()
            lit = px.count { p ->
                ((p shr 16) and 0xFF) + ((p shr 8) and 0xFF) + (p and 0xFF) > (median + max) / 2
            }
        }
        return lit
    }

    @Test
    fun `weapon outline covers enough of the cell to be readable`() {
        val lit = litPixels(SlotType.WEAPON)
        // Тонкий контур по трём путям на 96dp даёт сотни пикселей.
        // Меньше — значит линии сжались в пятно или исчезли.
        check(lit > 250) { "Контур пушки почти не виден: $lit пикселей" }
    }

    @Test
    fun `thin stroke does not smear the whole cell`() {
        val lit = litPixels(SlotType.WEAPON)
        val total = 96 * 96
        // Слишком большая доля = заливка или размазанный штрих.
        // Читаемый каркас занимает единицы процентов площади.
        check(lit < total / 2) { "Контур размазан: $lit из $total пикселей" }
    }

}
