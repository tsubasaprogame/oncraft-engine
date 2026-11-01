package org.oncraft.ui.desktop.theme

import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Неоновая рамка со свечением (дизайн-док §2.2).
 *
 * ## Почему `drawBehind`, а не `Modifier.border`
 *
 * `border` рисует прямоугольник со скруглением — он **не умеет**
 * `CornerCutShape`. Наш срез просто не отрисуется или ляжет поверх
 * контента прямоугольником.
 *
 * ## Почему не `Modifier.shadow`
 *
 * На Desktop тень прямоугольная и дорогая: при 24 ячейках в сетке это
 * заметно. Свечение здесь — три прохода `Stroke` с падающей альфой. Это
 * не настоящий blur, но на тёмном фоне разница невидима, а стоит копейки.
 *
 * ## Дозировка
 *
 * [glow] включается только на hover/выбор. Свечение на всех ячейках сразу
 * превращает сетку в кашу и убивает смысл акцента (см. `AppColors`).
 *
 * @param shape форма рамки — обычно `CornerCutShape`
 * @param color цвет линии; в покое `line`, при наведении `neon`
 * @param width толщина линии
 * @param glow радиус свечения; `0.dp` — без свечения
 */
fun Modifier.neonBorder(
    shape: Shape,
    color: Color,
    width: Dp = 1.dp,
    glow: Dp = 0.dp,
    glowColor: Color = color,
): Modifier = drawBehind {
    val strokePx = width.toPx()
    val glowPx = glow.toPx()
    val outline = shape.createOutline(size, layoutDirection, this)

    if (glowPx > 0f) {
        // Три прохода с падающей альфой: ближний ярче, дальний шире.
        // Порядок от дальнего к ближнему, чтобы яркая линия легла сверху.
        val passes = listOf(0.10f to 1.0f, 0.18f to 0.6f, 0.30f to 0.3f)
        for ((alpha, spread) in passes) {
            drawOutline(
                outline = outline,
                color = glowColor.copy(alpha = alpha),
                style = Stroke(width = strokePx + glowPx * spread),
            )
        }
    }

    drawOutline(
        outline = outline,
        color = color,
        style = Stroke(width = strokePx),
    )
}

/**
 * Готовая комбинация для слота: клип по форме + фон + рамка.
 *
 * Вынесено отдельно, потому что порядок важен: `clip` ДО `background`,
 * иначе фон закрасит срезанные углы прямоугольником.
 *
 * @param hovered включает неоновое свечение
 * @param selected рисует более толстую линию — выбор должен читаться
 *   даже когда рядом несколько подсвеченных hover'ом слотов
 */
fun Modifier.slotSurface(
    colors: AppColors,
    shape: Shape,
    hovered: Boolean,
    selected: Boolean = false,
    cut: Dp = 8.dp,
): Modifier {
    val surface = when {
        selected -> colors.panelRaised
        hovered -> colors.panelRaised
        else -> colors.panel
    }
    val border = when {
        selected -> colors.neon
        hovered -> colors.neon
        else -> colors.line
    }
    val width = if (selected) 2.dp else 1.dp
    val glow = when {
        selected -> 10.dp
        hovered -> 6.dp
        else -> 0.dp
    }

    return this
        .clip(shape)
        .background(surface, shape)
        .neonBorder(shape = shape, color = border, width = width, glow = glow)
}
