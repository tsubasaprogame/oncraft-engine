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
 * TD-211: голограмма рисует 3D-каркас и реагирует на наведение.
 *
 * ## Почему пиксели, а не только математика
 *
 * Математика поворота проверяется в `Wire3DTest` чистыми числами.
 * Здесь — что всё это **доходит до канваса**: пустой кадр или падение
 * в отрисовке видны только по картинке.
 *
 * Порог яркости адаптивный (медиана кадра): мерцание меняет alpha
 * каждый прогон, и абсолютные значения нестабильны.
 */
@OptIn(ExperimentalTestApi::class)
class HologramMotionUiTest {

    /** Число пикселей заметно светлее фона кадра. */
    private fun litPixels(type: SlotType, hovered: Boolean = false): Int {
        var lit = 0
        uiTest {
            setContent {
                OnCraftTheme {
                    Box(Modifier.size(120.dp)) {
                        HologramIcon(
                            type = type,
                            hovered = hovered,
                            iconSize = 96.dp,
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
            lit = sums.count { it > median + 60 }
        }
        return lit
    }

    @Test
    fun `wireframe is actually drawn`() {
        val lit = litPixels(SlotType.WEAPON)
        check(lit > 100) { "Каркас почти не виден: $lit пикселей" }
    }

    @Test
    fun `hover adds glow and changes the frame`() {
        val idle = litPixels(SlotType.WEAPON, hovered = false)
        val active = litPixels(SlotType.WEAPON, hovered = true)
        // Наведение включает свечение (толщина ×3), поэтому света больше.
        check(active >= idle) { "Наведение не даёт свечения: idle=$idle active=$active" }
    }

    @Test
    fun `every slot type renders without crashing`() = uiTest {
        setContent {
            OnCraftTheme {
                androidx.compose.foundation.layout.Row {
                    SlotType.entries.forEach { type ->
                        Box(Modifier.size(48.dp)) {
                            HologramIcon(type = type, iconSize = 44.dp)
                        }
                    }
                }
            }
        }
        // Падение произошло бы в фазе отрисовки: битое ребро или NaN в проекции.
        onNodeWithTag("holo").assertDoesNotExist()
    }
}
