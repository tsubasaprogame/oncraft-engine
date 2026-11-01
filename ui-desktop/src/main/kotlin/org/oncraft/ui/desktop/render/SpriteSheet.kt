package org.oncraft.ui.desktop.render

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize

/**
 * Спрайт-лист: сетка кадров внутри одной картинки.
 *
 * ## Зачем кадр считается от тика
 *
 * Кадр вычисляется **только** из номера игрового тика. Ни `Random()`,
 * ни wall clock не участвуют: в проекте есть реплей (TD-230), и если
 * анимация зависит от системного времени, при воспроизведении она
 * выглядит иначе, чем в живом прогоне. Тот же принцип, что у
 * `RenderState.bankDegrees` и шлейфа двигателя.
 *
 * ## Почему сетка проверяется
 *
 * Лист на 1024px с заявленными 8 колонками — это ровно 128px на кадр.
 * Если числа расходятся, `srcOffset` уезжает за границы картинки и
 * Skia рисует пустоту **без ошибки**. Поэтому [isUsable] проверяет,
 * что лист действительно делится на заявленную сетку.
 */
internal class SpriteSheet(
    val image: ImageBitmap,
    val columns: Int,
    val rows: Int,
) {
    val frameWidth: Int = if (columns > 0) image.width / columns else 0
    val frameHeight: Int = if (rows > 0) image.height / rows else 0
    val totalFrames: Int = (columns * rows).coerceAtLeast(0)

    /**
     * Лист можно использовать: есть кадры и размеры положительные.
     *
     * Проверка деления нацело — дешёвый способ поймать неверно
     * объявленную сетку. Остаток до 1 пикселя на кадр допустим: упаковщики
     * атласов иногда добавляют поле в один пиксель. Больший остаток
     * означает, что `columns`/`rows` не соответствуют картинке — тогда
     * `srcOffset` уедет за границы и Skia молча нарисует пустоту.
     */
    val isUsable: Boolean =
        columns > 0 && rows > 0 &&
            frameWidth > 0 && frameHeight > 0 &&
            image.width % columns <= 1 && image.height % rows <= 1

    /**
     * Прямоугольник кадра.
     *
     * Индекс приводится по модулю: анимация зациклена, и вызывающему
     * не нужно самому считать остаток. Отрицательный индекс тоже
     * безопасен — иначе `IntOffset` ушёл бы в минус и `drawImage`
     * молча нарисовал бы пустоту.
     */
    fun frameAt(frameIndex: Int): Pair<IntOffset, IntSize> {
        if (!isUsable) return IntOffset.Zero to IntSize(0, 0)
        val safe = ((frameIndex % totalFrames) + totalFrames) % totalFrames
        val col = safe % columns
        val row = safe / columns
        return IntOffset(col * frameWidth, row * frameHeight) to
            IntSize(frameWidth, frameHeight)
    }

    /**
     * Кадр по игровому тику.
     *
     * @param ticksPerFrame сколько тиков держится один кадр; минимум 1,
     *   иначе деление на ноль
     */
    fun frameAtTick(tick: Long, ticksPerFrame: Int): Pair<IntOffset, IntSize> {
        if (ticksPerFrame <= 0) return frameAt(0)
        val index = (tick / ticksPerFrame).toInt()
        return frameAt(index)
    }
}
