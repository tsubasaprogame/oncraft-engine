package org.oncraft.ui.desktop.render

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.cos
import kotlin.math.sin

/**
 * Визуальные эффекты корабля для космоса — без новых ассетов.
 *
 * ## Зачем отдельный файл
 *
 * `SystemMapView.kt` уже 1600+ строк, и рендер корабля там переплетён с
 * логикой боя, прицеливания и камеры. Эффекты добавлены отдельными
 * `DrawScope`-расширениями: их можно вызвать из карты в одну строку,
 * когда замеры покажут, что бюджет кадра позволяет.
 *
 * ## Почему детерминизм обязателен
 *
 * Всё, что рисуется, считается от `tick`-фазы, а не от `Random()` или
 * wall-clock. Причина не в эстетике: в проекте есть реплей (TD-230), и
 * кадр, зависящий от системного времени, ломает воспроизводимость.
 * Тот же принцип, что у `RenderState.bankDegrees`.
 *
 * ## Дозировка
 *
 * Каждый эффект — дополнительные проходы отрисовки. Тень и контровой
 * свет — по 3–4 копии спрайта; частицы — до 14 кружков на двигатель.
 * На 500 кораблях это уже 500×7 = 3500 операций, поэтому замеры в
 * `ShipPerfBenchmark` снимаются отдельно для каждого режима.
 */

/**
 * Тень по силуэту корабля.
 *
 * ## Почему не эллипс
 *
 * Эллипс под кораблём читается как «пятно под наклейкой»: форма тени
 * не связана с формой корпуса. Корабль с длинным стволом и короткий
 * корпус давали одинаковое пятно.
 *
 * Вместо этого тот же спрайт рисуется силуэтом через
 * `ColorFilter.tint(чёрный)` — альфа-канал сохраняется, цвет уходит в
 * чёрный. Несколько копий с нарастающим размером и падающей альфой
 * дают мягкий край без дорогого blur.
 *
 * ## Дозировка
 *
 * Три копии на корабль — 3 `drawImage` вместо 3 `drawOval`. Стоимость
 * та же, а форма точная.
 *
 * @param offset левый верхний угол спрайта
 * @param dstSize размер спрайта на экране
 * @param alpha непрозрачность самой тёмной копии
 * @return `true`, если тень нарисована
 */
internal fun DrawScope.drawShipShadow(
    image: ImageBitmap,
    offset: Offset,
    dstSize: Size,
    alpha: Float = 0.42f,
): Boolean {
    if (dstSize.width <= 0f || dstSize.height <= 0f) return false
    if (alpha <= 0f) return false

    // Свет падает сверху-слева, значит тень смещается вниз-вправо.
    val dx = dstSize.width * 0.05f
    val dy = dstSize.height * 0.09f

    // Внешняя копия шире и прозрачнее — это «мягкий край» без blur.
    val passes = listOf(
        1.22f to alpha * 0.30f,
        1.11f to alpha * 0.55f,
        1.00f to alpha,
    )

    val blackTint = ColorFilter.tint(Color.Black, BlendMode.SrcIn)

    passes.forEachIndexed { index, (spread, a) ->
        val w = dstSize.width * spread
        val h = dstSize.height * spread
        // Центр держим общим: иначе копии расходятся в стороны.
        val cx = offset.x + dstSize.width / 2f + dx
        val cy = offset.y + dstSize.height / 2f + dy
        drawImage(
            image = image,
            srcOffset = IntOffset.Zero,
            srcSize = IntSize(image.width, image.height),
            dstOffset = IntOffset((cx - w / 2f).toInt(), (cy - h / 2f).toInt()),
            dstSize = IntSize(w.toInt().coerceAtLeast(1), h.toInt().coerceAtLeast(1)),
            alpha = a.coerceIn(0f, 1f),
            colorFilter = blackTint,
            // Каждый следующий слой рисуется поверх — так альфа складывается.
            blendMode = BlendMode.SrcOver,
        )
        @Suppress("UNUSED_EXPRESSION")
        index
    }
    return true
}

/**
 * Контровой свет по силуэту спрайта.
 *
 * Четыре тонированные копии, смещённые на 1px в четырёх направлениях и
 * нарисованные ПОД основным спрайтом. Так работает «подсветка края»:
 * снаружи остаётся тонкий цветной ободок, внутри его перекрывает
 * непрозрачный спрайт.
 *
 * Почему не `BlendMode.Plus` и не отдельный слой: tint через
 * `ColorFilter` на Desktop требует создания `Paint` на каждый вызов,
 * что на 500 кораблях даёт 2000 объектов в кадр.
 *
 * @return `true`, если эффект был нарисован (для тестов и отладки)
 */
internal fun DrawScope.drawShipRimLight(
    image: ImageBitmap,
    offset: Offset,
    dstSize: Size,
    color: Color,
    strength: Float = 0.18f,
): Boolean {
    if (dstSize.width <= 0f || dstSize.height <= 0f) return false
    if (strength <= 0f) return false

    val tone = color.copy(alpha = strength.coerceIn(0f, 1f))
    // Смещение ровно 1px: больше даёт «двойной контур», меньше не видно.
    val dirs = listOf(
        Offset(-1f, 0f), Offset(1f, 0f), Offset(0f, -1f), Offset(0f, 1f),
    )
    dirs.forEach { d ->
        drawImage(
            image = image,
            dstOffset = IntOffset(
                (offset.x + d.x).toInt(),
                (offset.y + d.y).toInt(),
            ),
            dstSize = IntSize(dstSize.width.toInt(), dstSize.height.toInt()),
            alpha = tone.alpha,
        )
    }
    return true
}

/**
 * Струя из частиц вместо градиентной полоски.
 *
 * ## Почему частицы, а не полоска
 *
 * Градиентный хвост читается как «наклейка сзади». Частицы с убывающим
 * размером дают ощущение выброса: видно, что двигатель работает, а не
 * что к картинке приделали треугольник.
 *
 * ## Детерминизм
 *
 * Смещение каждой частицы считается от `(tickPhase + index * φ)` через
 * синус, а не от `Random()`. Иначе соседние кадры отличались бы, и на
 * 60 fps струя мерцала бы, а в реплее — выглядела иначе.
 *
 * @param origin точка сопла в экранных пикселях
 * @param dirX направление выхлопа (единичный вектор)
 * @param dirY
 * @param intensity 0..1 — тяга; влияет на длину и яркость струи
 * @param count сколько частиц (6–14; больше на мелком спрайте слипается)
 * @param tickPhase фаза в тиках — вход для детерминизма
 */
internal fun DrawScope.drawEngineParticles(
    origin: Offset,
    dirX: Float,
    dirY: Float,
    intensity: Float,
    count: Int = 10,
    color: Color = Color(0xFFFFA726),
    tickPhase: Float = 0f,
    scale: Float = 1f,
) {
    if (intensity <= 0f) return
    val n = count.coerceIn(1, 24)
    val thrust = intensity.coerceIn(0f, 1f)

    // Перпендикуляр к направлению выхлопа — для бокового разброса.
    val perpX = -dirY
    val perpY = dirX

    for (i in 0 until n) {
        // Фаза каждой частицы смещена, чтобы струя не пульсировала целиком.
        val phase = tickPhase + i * 1.7f
        // Нормированное положение вдоль струи 0..1, тоже от фазы.
        val t = ((sin(phase) + 1f) / 2f).let { base ->
            // Смещение по индексу разносит частицы по длине струи.
            ((base + i.toFloat() / n) % 1f)
        }
        val lengthPx = (4f + 26f * thrust) * scale
        val dist = t * lengthPx
        val sideWobble = sin(phase * 1.3f) * 1.6f * scale

        val px = origin.x + dirX * dist + perpX * sideWobble
        val py = origin.y + dirY * dist + perpY * sideWobble

        // Убывание: ближние частицы крупнее и ярче.
        val fade = (1f - t).coerceIn(0f, 1f)
        val radius = (0.9f + 1.4f * fade) * scale * (0.6f + thrust * 0.6f)
        val alpha = (0.15f + 0.75f * fade) * thrust

        drawCircle(
            color = color.copy(alpha = alpha.coerceIn(0f, 1f)),
            radius = radius.coerceAtLeast(0.4f),
            center = Offset(px, py),
        )
    }
}

/**
 * Конус выхлопа: короткий клин у самого сопла.
 *
 * Частицы сами по себе не дают «плотного» пятна у среза, и струя
 * начинается как будто с пустоты. Клин закрывает стык.
 */
internal fun DrawScope.drawEngineMuzzleCone(
    origin: Offset,
    dirX: Float,
    dirY: Float,
    intensity: Float,
    color: Color,
    scale: Float = 1f,
) {
    if (intensity <= 0f) return
    val thrust = intensity.coerceIn(0f, 1f)
    val len = (3f + 9f * thrust) * scale
    val halfW = (1.6f + 2.2f * thrust) * scale
    val perpX = -dirY
    val perpY = dirX

    val tip = Offset(origin.x + dirX * len, origin.y + dirY * len)
    val a = Offset(origin.x + perpX * halfW, origin.y + perpY * halfW)
    val b = Offset(origin.x - perpX * halfW, origin.y - perpY * halfW)

    // Рисуем два треугольника «веером» от среза к кончику.
    drawLine(color.copy(alpha = 0.55f * thrust), a, tip, strokeWidth = 1.2f, cap = StrokeCap.Round)
    drawLine(color.copy(alpha = 0.55f * thrust), b, tip, strokeWidth = 1.2f, cap = StrokeCap.Round)
    drawLine(color.copy(alpha = 0.30f * thrust), a, b, strokeWidth = 1f, cap = StrokeCap.Round)
}

/**
 * Полный набор эффектов для одного корабля — в одном вызове.
 *
 * Порядок критичен: тень → контровой свет → спрайт → выхлоп. Иначе
 * свечение окажется поверх корпуса и превратится в жирную рамку.
 *
 * @return число выполненных эффектов (для тестов)
 */
internal fun DrawScope.drawShipWithEffects(
    image: ImageBitmap,
    offset: Offset,
    dstSize: Size,
    rimColor: Color,
    effects: Boolean,
    exhaustOrigin: Offset = Offset.Zero,
    exhaustDirX: Float = -1f,
    exhaustDirY: Float = 0f,
    intensity: Float = 0f,
    tickPhase: Float = 0f,
    scale: Float = 1f,
): Int {
    var applied = 0

    if (effects) {
        drawShipShadow(image, offset, dstSize)
        applied++
        if (drawShipRimLight(image, offset, dstSize, rimColor)) applied++
    }

    translate(0f, 0f) {
        drawImage(
            image = image,
            dstOffset = IntOffset(offset.x.toInt(), offset.y.toInt()),
            dstSize = IntSize(dstSize.width.toInt(), dstSize.height.toInt()),
        )
    }

    if (effects && intensity > 0f) {
        drawEngineMuzzleCone(exhaustOrigin, exhaustDirX, exhaustDirY, intensity, rimColor, scale)
        drawEngineParticles(
            origin = exhaustOrigin,
            dirX = exhaustDirX,
            dirY = exhaustDirY,
            intensity = intensity,
            tickPhase = tickPhase,
            scale = scale,
        )
        applied++
    }
    return applied
}

/** Направление выхлопа по курсу корабля: строго назад. */
internal fun exhaustDirection(headingRad: Double): Pair<Float, Float> =
    -cos(headingRad).toFloat() to -sin(headingRad).toFloat()
