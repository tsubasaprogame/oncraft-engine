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
import kotlinx.coroutines.launch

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
    iconSize: Dp = 88.dp,
    spinning: Boolean = false,
    /**
     * Тир модуля 1..3. Влияет на геометрию, а не на цвет: у Mk2 два ствола,
     * у Mk3 — три плюс рёбра. Игрок видит силу прямо в сетке.
     */
    tier: Int = 1,
    /**
     * ACTIVITY Фаза 6: заливать ли грани.
     *
     * Выключено по умолчанию, чтобы старый вид не менялся молча.
     * Включать можно смело: `HologramCost` показал, что заливка
     * добавляет ~0.3% вызовов на сетку (см. 3D-ROADMAP §8a).
     */
    withFaces: Boolean = false,
) {
    val colors = appColors

    // 3D-ROADMAP 2.2: число сегментов от размера иконки.
    //
    // Ключ remember включает detail: иначе после смены размера
    // осталась бы модель со старой густотой линий.
    val detail = when {
        iconSize.value < 56f -> 8
        iconSize.value < 80f -> 10
        else -> 14
    }
    val model = remember(type, tier, detail) { wireModel(type, tier, detail) }

    // Поворот вокруг Y: при наведении -45° → +45° и обратно.
    // Именно матрица + перспектива дают реальное вращение, а не сжатие.
    val sweep = remember { Animatable(0f) }
    LaunchedEffect(hovered) {
        if (hovered) {
            sweep.animateTo(45f, tween(420, easing = FastOutSlowInEasing))
            sweep.animateTo(-45f, tween(680, easing = FastOutSlowInEasing))
            sweep.animateTo(0f, tween(300, easing = FastOutSlowInEasing))
        } else {
            // Курсор ушёл раньше окончания — доезжаем к нулю, иначе
            // фигура замирает повёрнутой навсегда.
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

    // Idle-покачивание: медленные ~12° туда-обратно за 10 с.
    // Без него сетка выглядит мёртвой, но быстрое вращение отвлекает —
    // амплитуда намеренно мала.
    val idleTransition = rememberInfiniteTransition(label = "idle")
    val idle by idleTransition.animateFloat(
        initialValue = -6f,
        targetValue = 6f,
        animationSpec = infiniteRepeatable(
            animation = tween(5000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "idleSway",
    )

    val rotationYValue = when {
        spinning -> spin
        hovered -> sweep.value
        else -> idle
    }

    Canvas(
        modifier
            .size(iconSize)
            .graphicsLayer {
                // Изометрия уже даёт объём — сжатий и поворотов нет.
                alpha = flicker
            }
    ) {
        val tone = if (hovered) colors.neon else colors.neonDim
        // Штрих тонкий — чертёж, не каракуля.
        // 0.75.dp, а не 1: на маленьком канвасе 1dp уже выглядит жирно.
        val strokePx = 0.75f.dp.toPx()

        // Настоящий 3D: поворот матрицей + перспектива + вписывание в квадрат.
        // Масштаб считается по факту после поворота — иначе при вращении
        // фигура вылезала бы за слот или болталась крошкой в центре.
        val frame = buildFrame(
            model = model,
            angleRad = Math.toRadians(rotationYValue.toDouble()).toFloat(),
            size = this.size.width,
            inset = 0.10f,
        )

        val stroke = strokePx

        // Обвязка чертежа: сетка + осевые всегда, размерные — только
        // под курсором. На 24 слотах размерные линии превратили бы
        // сетку в частокол.
        // ACTIVITY Фаза 6: заливка граней ПЕРЕД линиями.
        //
        // Порядок важен: контур должен лежать поверх заливки, иначе
        // грани перекроют рёбра и чертёж превратится в пятно.
        // Грани уже отсеяны по обращению и отсортированы в buildFrame.
        frame.faces.forEach { (points, normalZ) ->
            if (withFaces && points.size >= 3) {
                val path = Path().apply {
                    moveTo(points[0].x, points[0].y)
                    for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
                    close()
                }
                // Flat shading: грань, смотрящая прямо на камеру, светлее.
                // Диапазон узкий намеренно — при широком куб превращается
                // в пятно из разных цветов.
                val shade = (0.10f + normalZ.coerceIn(0f, 1f) * 0.18f)
                drawPath(
                    path = path,
                    color = colors.neon.copy(alpha = shade),
                    style = androidx.compose.ui.graphics.drawscope.Fill,
                )
            }
        }

        drawBlueprintDetails(frame, colors.neon, includeDimensions = hovered)

        // Свечение — три прохода, как на референсе: широкий ореол,
        // средний слой и яркое ядро поверх. Один проход читается
        // как толстая линия, а не как свет.
        //
        // Без наведения остаётся слабый ореол: голограмма должна
        // светиться всегда, иначе в сетке она выглядит мёртвой.
        val glowAlpha = if (hovered) 0.16f else 0.07f
        frame.edges.forEach { (a, b) ->
            drawLine(
                color = colors.neon.copy(alpha = glowAlpha),
                start = a,
                end = b,
                strokeWidth = stroke * 3f,
                cap = androidx.compose.ui.graphics.StrokeCap.Round,
            )
        }
        if (hovered) {
            frame.edges.forEach { (a, b) ->
                drawLine(
                    color = colors.neon.copy(alpha = 0.32f),
                    start = a,
                    end = b,
                    strokeWidth = stroke * 1.8f,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                )
            }
        }
        frame.edges.forEach { (a, b) ->
            drawLine(
                color = tone,
                start = a,
                end = b,
                strokeWidth = stroke,
                cap = androidx.compose.ui.graphics.StrokeCap.Round,
            )
        }

        // Узлы в вершинах — после каркаса, чтобы точки читались поверх линий.
        drawVertexDots(frame, tone)

        // Скрытые линии чертежа: у сканера главная ось идёт «в глубину»,
        // и сплошной линией она читается как ещé одно ребро. Пунктир
        // говорит «это внутри» — приём с референсов.
        if (hovered && type == SlotType.SCANNER) {
            val cx = frame.centerX
            drawDashedEdge(
                from = Offset(cx, frame.minY),
                to = Offset(cx, frame.maxY),
                color = colors.neon.copy(alpha = 0.22f),
                strokePx = stroke,
            )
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

