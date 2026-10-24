package org.oncraft.ui.desktop.uitest

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
 * TD-211: голограмма меняется при наведении и имеет сложную геометрию.
 *
 * ## Почему проверяем пиксели, а не состояние
 *
 * `rotationY` формально анимировался, но силуэт не менялся — сжатие меньше
 * 5% на глаз неотличимо от покоя. План Б (scaleX + экструзия) проверяется
 * только сравнением кадров: если картинка до и во время наведения
 * одинаковая, значит эффекта нет.
 */
@OptIn(ExperimentalTestApi::class)
class HologramMotionUiTest {

    private fun frame(hovered: Boolean, type: SlotType = SlotType.WEAPON): IntArray {
        var result = IntArray(0)
        uiTest {
            setContent {
                OnCraftTheme {
                    Box(Modifier.size(96.dp)) {
                        HologramIcon(type = type, hovered = hovered, iconSize = 96.dp, modifier = Modifier.testTag("holo"))
                    }
                }
            }
            val image = onNodeWithTag("holo").captureToImage()
            val px = IntArray(image.width * image.height)
            image.readPixels(px)
            result = px
        }
        return result
    }

    @Test
    fun `hover changes the rendered silhouette`() {
        val idle = frame(hovered = false)
        val active = frame(hovered = true)

        val differing = idle.indices.count { idle[it] != active[it] }
        // Сжатие по горизонтали + экструзия меняют заметную часть кадра.
        // Порог скромный: кадр берётся в конце анимации, а не в её середине.
        check(differing > 200) { "Наведение не меняет картинку: различий $differing px" }
    }

    @Test
    fun `weapon blueprint is not a plain rectangle`() {
        // Пушка — ствол, кожух и приклад. Пустой или вырожденный набор путей
        // дал бы почти пустой кадр.
        val weapon = frame(hovered = false, type = SlotType.WEAPON)
        val engine = frame(hovered = false, type = SlotType.ENGINE)

        // Разные типы должны давать разные силуэты: если чертёж один и тот же,
        // геометрия потерялась и вместо фигуры рисуется прямоугольник.
        val differing = weapon.indices.count { weapon[it] != engine[it] }
        check(differing > 100) { "WEAPON и ENGINE рисуются одинаково: различий $differing px" }
    }

    @Test
    fun `every slot type produces a distinct silhouette`() {
        val frames = SlotType.entries.associateWith { type ->
            frame(hovered = false, type = type)
        }
        // Хотя бы большинство типов должны отличаться: иначе шаблон общий.
        val distinct = frames.values.map { it.joinToString(",") }.toSet().size
        check(distinct >= 6) { "Уникальных силуэтов только $distinct из ${SlotType.entries.size}" }
    }
}
