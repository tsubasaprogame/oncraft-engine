package org.oncraft.ui.desktop.theme

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.oncraft.entity.model.SlotType

/**
 * Процедурная голограмма модуля (дизайн-док §2, вариант C).
 *
 * ## Почему рисуем, а не берём картинки
 *
 * Двенадцать типов слотов × три тира — это 36 ассетов, которые надо
 * нарисовать, положить в репозиторий и поддерживать при каждом изменении
 * баланса. Геометрия из кода масштабируется бесплатно: новый тип слота —
 * десять строк, а не новая картинка.
 *
 * ## Что делает её голограммой
 *
 * 1. **Поворот по Y на hover.** `cameraDistance` меньше дефолтных
 *    `8 × density` — только тогда появляется перспектива. При 12f, как
 *    в первом примере, поворот выглядит плоским сжатием.
 * 2. **Один проход, не вечное вращение.** Голограмма, крутящаяся
 *    бесконечно, через десять секунд раздражает. Здесь дуга 0 → 25 → 0
 *    за 700 мс, срабатывает на входе курсора.
 * 3. **Scanlines поверх контура** — тот же приём, что на всём окне.
 *
 * ## Кэш
 *
 * `Path` строится один раз на тип слота через `remember`. Иначе при
 * двадцати четырёх ячейках в сетке и 60 fps это 1440 объектов в секунду.
 *
 * @param hovered включает поворот и усиливает свечение
 * @param spinning вечное вращение — для легендарных предметов
 */
@Composable
fun HologramIcon(
    type: SlotType,
    hovered: Boolean = false,
    modifier: Modifier = Modifier,
    iconSize: Dp = 56.dp,
    spinning: Boolean = false,
) {
    val colors = appColors

    // Кэш геометрии: ключ — тип слота.
    val paths = remember(type) { buildBlueprint(type) }

    // План Б: имитация поворота через scaleX.
    //
    // `rotationY` на Desktop-рендере даёт меньше 5% изменения силуэта и
    // читается как «ничего не произошло». Сжатие по горизонтали работает
    // на любом бэкенде и видно сразу.
    val sweep = remember { Animatable(0f) }
    LaunchedEffect(hovered) {
        if (hovered) {
            sweep.animateTo(28f, tween(320, easing = FastOutSlowInEasing))
            sweep.animateTo(0f, tween(380, easing = FastOutSlowInEasing))
        } else {
            // Курсор ушёл раньше, чем дуга завершилась — доезжаем к нулю,
            // иначе силуэт замирает повёрнутым навсегда.
            sweep.animateTo(0f, tween(180))
        }
    }

    // Сканирующий луч: пробегает слева направо один раз на входе курсора.
    val beam = remember { Animatable(0f) }
    LaunchedEffect(hovered) {
        if (hovered) {
            beam.snapTo(0f)
            beam.animateTo(1f, tween(620, easing = LinearEasing))
        }
    }

    // Мерцание: голограмма не должна выглядеть мёртвой в статике.
    // Амплитуда узкая (0.85..1.0) — при большем размахе текст рядом
    // начинает «дышать» и отвлекать.
    val flickerTransition = rememberInfiniteTransition(label = "flicker")
    val flicker by flickerTransition.animateFloat(
        initialValue = 0.85f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(2400, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "flickerAlpha",
    )

    // Вечное вращение — только для легендарных.
    val transition = rememberInfiniteTransition(label = "hologram")
    val spin by transition.animateFloat(
        initialValue = -25f,
        targetValue = 25f,
        animationSpec = infiniteRepeatable(
            animation = tween(2600, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "spin",
    )

    val rotationYValue = when {
        spinning -> spin
        hovered -> sweep.value
        else -> 0f
    }

    // Угол → коэффициент сжатия по горизонтали.
    // cos(28°) ≈ 0.88 — слишком слабо, поэтому усиливаем: 1.0 → 0.72.
    // Вне наведения ровно 1.0, без дрейфа.
    val squeeze = 1f - (rotationYValue / 28f) * 0.28f

    Canvas(
        modifier
            .size(iconSize)
            .graphicsLayer {
                // План Б: не rotationY, а горизонтальное сжатие — оно видно
                // на любом рендерере, включая software-бэкенд.
                scaleX = squeeze
                alpha = flicker
            }
    ) {
        val tone = if (hovered) colors.neon else colors.neonDim
        val stroke = Stroke(width = 1.5.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)

        // Геометрия построена в долях 0..1, а drawPath ждёт пиксели.
        // Без scale весь чертёж рисуется в точке 0..1 px — в углу ячейки
        // видна одна точка, а не силуэт.
        //
        // inset = 0.18: чертёж занимает ~64% площади. Меньше — фигура прилипает
        // к неоновой рамке и читается слитно с ней.
        val inset = 0.18f
        val span = (1f - inset * 2f)
        val scaleX = size.width * span
        val scaleY = size.height * span
        val originX = size.width * inset
        val originY = size.height * inset

        // Порядок важен: translate ДО scale — обе величины в пикселях.
        // Внутри scale единицы уже умножены, и деление на scaleX сжимало
        // чертёж в 1/scale (силуэт уезжал в левый верхний угол).
        translate(originX, originY) {
            scale(scaleX, scaleY, pivot = Offset.Zero) {
                // Экструзия: тот же чертёж со сдвигом — даёт «толщину».
                // При сжатии по горизонтали два контура расходятся в проекции,
                // и плоский силуэт читается как объёмный.
                val depth = 0.024f * (1f - squeeze) / 0.28f
                if (depth > 0.001f) {
                    translate(depth, depth * 0.6f) {
                        paths.forEach { path ->
                            drawPath(
                                path,
                                color = colors.neonDim.copy(alpha = 0.45f),
                                style = stroke,
                            )
                        }
                    }
                }

                paths.forEach { path ->
                    drawPath(path, color = tone, style = stroke)
                }

                // Свечение — только при наведении, чтобы не жечь кадры на всех слотах.
                if (hovered) {
                    paths.forEach { path ->
                        drawPath(path, color = colors.neon.copy(alpha = 0.18f), style = Stroke(3.dp.toPx()))
                    }
                }
            }
        }

        // Сканирующий луч: узкая вертикальная полоса, пробегающая по ячейке.
        if (beam.value > 0f && beam.value < 1f) {
            val beamX = beam.value * this.size.width
            val beamWidth = 10.dp.toPx()
            drawRect(
                brush = androidx.compose.ui.graphics.Brush.horizontalGradient(
                    colors = listOf(
                        Color.Transparent,
                        colors.neon.copy(alpha = 0.35f),
                        Color.Transparent,
                    ),
                    startX = beamX - beamWidth,
                    endX = beamX + beamWidth,
                ),
                topLeft = Offset(beamX - beamWidth, 0f),
                size = androidx.compose.ui.geometry.Size(beamWidth * 2f, this.size.height),
            )
        }

        // Scanlines поверх — эффект проекции.
        var y = 0f
        while (y < this.size.height) {
            drawLine(
                color = colors.void.copy(alpha = 0.22f),
                start = Offset(0f, y),
                end = Offset(this.size.width, y),
                strokeWidth = 1f,
            )
            y += 3.dp.toPx()
        }
    }
}

/**
 * Геометрия силуэта по типу слота.
 *
 * Координаты задаются в относительных долях (0..1) и умножаются на размер
 * канваса — так один и тот же чертёж работает и в ячейке 56dp, и в тултипе.
 */
private fun buildBlueprint(type: SlotType): List<Path> = when (type) {
        SlotType.WEAPON -> listOf(
            // Ствол
            line(0.15f, 0.5f, 0.75f, 0.5f),
            // Кожух
            rect(0.25f, 0.32f, 0.6f, 0.68f),
            // Приклад
            line(0.15f, 0.35f, 0.15f, 0.65f),
        )

        SlotType.SHIELD, SlotType.SHIELD_SPECIAL -> listOf(
            // Шестиугольник + концентрический контур
            polygon(6, 0.5f, 0.5f, 0.42f),
            polygon(6, 0.5f, 0.5f, 0.26f),
        )

        SlotType.ENGINE -> listOf(
            // Корпус
            rect(0.28f, 0.3f, 0.68f, 0.7f),
            // Сопло
            polyPath(listOf(0.28f to 0.7f, 0.2f to 0.85f, 0.5f to 0.85f, 0.68f to 0.7f)),
        )

        SlotType.REACTOR -> listOf(
            rect(0.25f, 0.25f, 0.75f, 0.75f),
            line(0.5f, 0.1f, 0.5f, 0.25f),
            line(0.5f, 0.75f, 0.5f, 0.9f),
            polygon(4, 0.5f, 0.5f, 0.16f),
        )

        SlotType.HULL -> listOf(
            // Секция корпуса: рама + рёбра
            rect(0.15f, 0.3f, 0.85f, 0.7f),
            line(0.32f, 0.3f, 0.32f, 0.7f),
            line(0.5f, 0.3f, 0.5f, 0.7f),
            line(0.68f, 0.3f, 0.68f, 0.7f),
        )

        SlotType.SCANNER -> listOf(
            // Радар: дуги
            arc(0.5f, 0.5f, 0.4f, 200f, 140f),
            arc(0.5f, 0.5f, 0.26f, 200f, 140f),
            line(0.5f, 0.5f, 0.78f, 0.3f),
        )

        SlotType.LOCATOR -> listOf(
            polygon(3, 0.5f, 0.45f, 0.36f),
            line(0.5f, 0.68f, 0.5f, 0.88f),
        )

        SlotType.FUEL -> listOf(
            rect(0.3f, 0.28f, 0.7f, 0.78f),
            line(0.4f, 0.32f, 0.4f, 0.74f),
            line(0.6f, 0.32f, 0.6f, 0.74f),
        )

        SlotType.CARGO -> listOf(
            rect(0.22f, 0.32f, 0.78f, 0.72f),
            line(0.22f, 0.52f, 0.78f, 0.52f),
        )

        SlotType.SPECIAL, SlotType.UTILITY -> listOf(
            polygon(6, 0.5f, 0.5f, 0.34f),
            polygon(6, 0.5f, 0.5f, 0.18f),
        )
    }

// --- примитивы построения путей ---

private fun line(x1: Float, y1: Float, x2: Float, y2: Float): Path = Path().apply {
    moveTo(x1, y1)
    lineTo(x2, y2)
}

private fun rect(l: Float, t: Float, r: Float, b: Float): Path = Path().apply {
    moveTo(l, t); lineTo(r, t); lineTo(r, b); lineTo(l, b); close()
}

private fun polygon(sides: Int, cx: Float, cy: Float, r: Float): Path = Path().apply {
    for (i in 0 until sides) {
        val a = (Math.PI * 2 * i / sides - Math.PI / 2).toFloat()
        val x = cx + r * kotlin.math.cos(a)
        val y = cy + r * kotlin.math.sin(a)
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}

private fun arc(cx: Float, cy: Float, r: Float, startDeg: Float, sweepDeg: Float): Path =
    Path().apply {
        addArc(
            androidx.compose.ui.geometry.Rect(cx - r, cy - r, cx + r, cy + r),
            startDeg, sweepDeg,
        )
    }

/** Путь по списку точек — для несимметричных силуэтов (сопло, крылья). */
private fun polyPath(points: List<Pair<Float, Float>>): Path = Path().apply {
    points.forEachIndexed { i, (x, y) ->
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}
