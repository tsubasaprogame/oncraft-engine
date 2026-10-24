package org.oncraft.ui.desktop.theme

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/**
 * Прямоугольник со срезанными углами — язык панелей (дизайн-док §2.2).
 *
 * ## Почему свой Shape, а не `RoundedCornerShape`
 *
 * Скругление читается как «кнопка из веба», срез — как «корпус прибора».
 * Для Sci-Fi нужен именно срез: у него нет аналога в Material, и он сразу
 * отделяет интерфейс от типового Compose-приложения.
 *
 * ## Почему режем не все углы
 *
 * Симметричный срез по четырём углам даёт восьмиугольник и теряет
 * направление. Здесь срезаны верх-право и низ-лево, остальные прямые:
 * у фигуры появляется диагональный «поток».
 *
 * @param cut размер среза по каждой из осей
 */
class CornerCutShape(
    private val cut: Dp = 8.dp,
) : Shape {

    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val c = with(density) { cut.toPx() }
            // Срез не может превышать половину меньшей стороны, иначе
            // на узких ячейках фигура вырождается в треугольник.
            .coerceAtMost(minOf(size.width, size.height) / 2f)

        val path = Path().apply {
            moveTo(0f, 0f)
            lineTo(size.width - c, 0f)
            lineTo(size.width, c)                       // верх-право
            lineTo(size.width, size.height)
            lineTo(c, size.height)
            lineTo(0f, size.height - c)                 // низ-лево
            close()
        }

        return Outline.Generic(path)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CornerCutShape) return false
        return cut == other.cut
    }

    override fun hashCode(): Int = cut.hashCode()
}

/** Форма без среза — когда нужен прямоугольник, но параметр требует Shape. */
val RectShape: Shape = CornerCutShape(0.dp)
