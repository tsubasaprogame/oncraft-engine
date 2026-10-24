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
) {
    val colors = appColors

    // Кэш геометрии: ключ — тип слота.
    val paths = remember(type) { buildBlueprint(type) }
    val edges = paths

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

    // Угол больше не нужен: изометрия даёт объём в статике,
    // а hover только приподнимает фигуру и включает свечение.
    val liftFraction = sweep.value / 28f

    Canvas(
        modifier
            .size(iconSize)
            .graphicsLayer {
                // Изометрия уже даёт объём — сжатий и поворотов нет.
                alpha = flicker
            }
    ) {
        val tone = if (hovered) colors.neon else colors.neonDim
        // Штрих объявлен ВНЕ scale: внутри scale толщина умножается на
        // коэффициент масштаба, и на малом канвасе линия превращается
        // в размазанное пятно — силуэт перестаёт читаться.
        //
        // 1.dp, а не 1.5: на 88dp линия 1.5dp занимает 1.7% ширины, но
        // при наложении текста и мерцании кажется толстой.
        val strokePx = 1.dp.toPx()

        // Геометрия построена в долях 0..1, а drawPath ждёт пиксели.
        // Без scale весь чертёж рисуется в точке 0..1 px — в углу ячейки
        // видна одна точка, а не силуэт.
        //
        // inset = 0.06: чертёж занимает ~88% площади. При 0.18 силуэт
        // сжимался до 64% и мелкие детали (ствол, сопло) не читались.
        val inset = 0.06f
        val span = (1f - inset * 2f)
        val scaleX = size.width * span
        val scaleY = size.height * span
        val originX = size.width * inset
        val originY = size.height * inset

        // Порядок важен: translate ДО scale — обе величины в пикселях.
        // Внутри scale единицы уже умножены, и деление на scaleX сжимало
        // чертёж в 1/scale (силуэт уезжал в левый верхний угол).
        translate(originX, originY - liftFraction * 6.dp.toPx()) {
            scale(scaleX, scaleY, pivot = Offset.Zero) {
                // Компенсация масштаба: внутри scale толщина штриха множится
                // на коэффициент. Делим — линия остаётся ровно 1dp.
                val sx = scaleX / size.width
                val sy = scaleY / size.height
                val inv = if (sx > 0f && sy > 0f) 1f / ((sx + sy) / 2f) else 1f
                val stroke = Stroke(
                    width = strokePx * inv,
                    cap = androidx.compose.ui.graphics.StrokeCap.Round,
                )

                fun emit(color: Color, w: Float) {
                    val s = Stroke(width = w, cap = androidx.compose.ui.graphics.StrokeCap.Round)
                    edges.forEach { (a, b) -> drawLine(color, a, b, strokeWidth = s.width) }
                }

                // Свечение — только при наведении.
                if (hovered) emit(colors.neon.copy(alpha = 0.16f), stroke.width * 3f)

                emit(tone, stroke.width)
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
 * Изометрический каркас модуля по типу слота.
 *
 * ## Почему изометрия
 *
 * `rotationY` на Desktop давал меньше 5% изменения силуэта, `scaleX` — плоское
 * сжатие. Изометрия показывает три грани честно и читается в статике.
 *
 * Координаты модели — примерно −1..1 по каждой оси, `z` вверх.
 * Масштаб до пикселей делает вызывающий.
 */
internal fun buildBlueprint(type: SlotType): List<Pair<Offset, Offset>> = when (type) {
    // Пушка: корпус-параллелепипед + вытянутый ствол вбок + кожух
    SlotType.WEAPON -> listOf(
        isoBox(0f, 0f, 0f, 0.55f, 0.32f, 0.26f) +
            isoBox(0.95f, 0f, 0.12f, 0.55f, 0.10f, 0.10f) +
            // Приклад сзади
            isoBox(-0.85f, 0f, -0.05f, 0.18f, 0.18f, 0.18f)
    ).flatten()

    // Двигатель: куб корпуса + расширяющееся сопло снизу
    SlotType.ENGINE -> (
        isoBox(0f, 0f, 0.15f, 0.5f, 0.5f, 0.4f) +
            isoCone(0f, 0f, -0.35f, 0.28f, 0.55f, 0.45f)
        )

    // Щит: изометрический шестиугольник + концентрические кольца
    SlotType.SHIELD, SlotType.SHIELD_SPECIAL -> (
        isoEllipse(0f, 0f, 0f, 0.75f, 0.75f) +
            isoEllipse(0f, 0f, 0f, 0.48f, 0.48f) +
            isoEllipse(0f, 0f, 0.28f, 0.75f, 0.75f) +
            isoBox(0f, 0f, 0f, 0.12f, 0.12f, 0.34f)
        )

    // Реактор: центральный куб + четыре стойки по углам
    SlotType.REACTOR -> (
        isoBox(0f, 0f, 0f, 0.34f, 0.34f, 0.34f) +
            isoEllipse(0f, 0f, 0.36f, 0.5f, 0.5f)
        )

    // Корпус корабля: широкий блок + рёбра сверху
    SlotType.HULL -> (
        isoBox(0f, 0f, 0f, 0.85f, 0.36f, 0.26f) +
            isoEllipse(0f, 0f, 0.28f, 0.6f, 0.24f)
        )

    // Сканер: радар — кольца и луч
    SlotType.SCANNER -> (
        isoEllipse(0f, 0f, 0f, 0.75f, 0.75f) +
            isoEllipse(0f, 0f, 0.12f, 0.5f, 0.5f) +
            listOf(
                iso(0f, 0f, 0f) to iso(0.7f, 0.7f, 0f),
                iso(0f, 0f, 0f) to iso(-0.7f, 0.7f, 0f),
            )
        )

    // Локатор: высокий узкий блок с антенной
    SlotType.LOCATOR -> (
        isoBox(0f, 0f, 0f, 0.3f, 0.3f, 0.4f) +
            listOf(iso(0f, 0f, 0.4f) to iso(0f, 0f, 0.95f)) +
            isoEllipse(0f, 0f, 0.95f, 0.18f, 0.18f, 12)
        )

    // Топливо: бак — два куба и обручи
    SlotType.FUEL -> (
        isoBox(0f, 0f, 0f, 0.45f, 0.45f, 0.6f) +
            isoEllipse(0f, 0f, 0.3f, 0.46f, 0.46f) +
            isoEllipse(0f, 0f, -0.3f, 0.46f, 0.46f)
        )

    // Карго: низкий широкий контейнер
    SlotType.CARGO -> (
        isoBox(0f, 0f, 0f, 0.8f, 0.5f, 0.3f) +
            isoEllipse(0f, 0f, 0.32f, 0.5f, 0.3f)
        )

    // Прочее: нейтральный блок с кольцом
    SlotType.SPECIAL, SlotType.UTILITY -> (
        isoBox(0f, 0f, 0f, 0.45f, 0.45f, 0.35f) +
            isoEllipse(0f, 0f, 0.38f, 0.55f, 0.55f)
        )
}

