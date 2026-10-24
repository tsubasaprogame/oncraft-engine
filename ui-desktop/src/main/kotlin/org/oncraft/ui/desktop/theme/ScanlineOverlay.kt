package org.oncraft.ui.desktop.theme

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Эффект ЭЛТ-монитора: тонкие горизонтальные линии поверх содержимого.
 *
 * ## Почему `drawWithContent`, а не `drawBehind`
 *
 * `drawBehind` рисует **под** контентом — линии окажутся за панелями и их
 * не будет видно. Здесь нужен слой **поверх** всего, поэтому сначала
 * `drawContent()`, затем линии.
 *
 * ## Почему это безопасно
 *
 * Линия на каждые [lineSpacing] пикселей при alpha [alpha]: суммарно
 * затемняется лишь малая доля площади (≈2 при alpha 0.06), текст не страдает.
 * Никаких циклов по каждому пикселю — только `drawLine`, который на Desktop
 * рисуется аппаратно.
 *
 * ## Дозировка
 *
 * Эффект задумывался как намёк. При `alpha` выше 0.10 линии начинают
 * читаться как артефакт, а при `lineSpacing` меньше 3dp — сливаются в серую
 * пелену. Значения по умолчанию подобраны с запасом в безопасную сторону.
 *
 * @param color цвет линий; по умолчанию чёрный — он не спорит с палитрой
 * @param alpha прозрачность одной линии
 * @param lineSpacing шаг между линиями
 */
fun Modifier.scanlines(
    color: Color = Color.Black,
    alpha: Float = 0.06f,
    lineSpacing: Dp = 3.dp,
): Modifier = drawWithContent {
    drawContent()

    val step = lineSpacing.toPx()
    if (step <= 0f) return@drawWithContent

    val stroke = 1.dp.toPx()
    var y = 0f
    while (y < size.height) {
        drawLine(
            color = color.copy(alpha = alpha),
            start = Offset(0f, y),
            end = Offset(size.width, y),
            strokeWidth = stroke,
        )
        y += step
    }
}

/**
 * Виньетка: затемнение к краям экрана.
 *
 * Даёт ощущение «глубины» панели и заодно прячет резкие края окна. Рисуется
 * единственным прямоугольником с радиальным альфа-переходом — без цикла по
 * пикселям, поэтому стоит почти ничего.
 *
 * @param strength насколько темно по углам; 0 — выключено
 */
fun Modifier.vignette(
    strength: Float = 0.35f,
    color: Color = Color.Black,
): Modifier = drawWithContent {
    drawContent()
    if (strength <= 0f) return@drawWithContent

    val edge = size.minDimension * 0.45f
    drawRect(
        brush = androidx.compose.ui.graphics.Brush.radialGradient(
            colors = listOf(color.copy(alpha = 0f), color.copy(alpha = strength)),
            center = Offset(size.width / 2f, size.height / 2f),
            radius = size.maxDimension * 0.75f,
        ),
        size = Size(size.width, size.height),
    )
}
