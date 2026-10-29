package org.oncraft.ui.desktop.render

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs

/**
 * Псевдо-3D крен: половина спрайта сжимается по X, вторая остаётся.
 *
 * ## Почему это, а не наклон целого спрайта
 *
 * `rotationZ` на крен уже есть (`RenderState.bankDegrees`) и даёт ощущение
 * манёвра, но спрайт остаётся плоским. Настоящий поворот вокруг
 * продольной оси показал бы одну половину корпуса шире другой — именно
 * это и имитирует сжатие **одной** половины.
 *
 * ## Главная ловушка — шов
 *
 * При `bank == 0` корабль должен выглядеть **как единое целое**. Раздельная
 * отрисовка двух половин даёт волосяной шов на стыке (антиалиасинг краёв),
 * а также градиент, который начинается не с нуля. Поэтому при малом крене
 * рисуется обычный целый спрайт, и только начиная с [MIN_BANK_FOR_SPLIT]
 * включается разбиение.
 *
 * ## Координаты
 *
 * Половинки делятся в системе координат **спрайта** (до поворота по курсу),
 * иначе при курсе «вправо» сжималась бы верхняя половина вместо правой.
 */

/**
 * Порог, ниже которого корабль рисуется целиком.
 *
 * Полградуса крена визуально не отличить от нуля, а шов уже заметен.
 */
internal const val MIN_BANK_FOR_SPLIT = 0.5f

/**
 * Максимальное сжатие уходящей половины.
 *
 * 0.75 при полном крене (16°): сильнее — спрайт выглядит разорванным,
 * слабее — эффекта не видно.
 */
internal const val MAX_HALF_SQUASH = 0.75f

/** Коэффициент сжатия для половины, уходящей от камеры. */
internal fun squashForBank(bankDegrees: Float, maxBankDegrees: Float = 16f): Float {
    if (maxBankDegrees <= 0f) return 1f
    val t = (abs(bankDegrees) / maxBankDegrees).coerceIn(0f, 1f)
    return 1f - (1f - MAX_HALF_SQUASH) * t
}

/** Максимальное растяжение спрайта вдоль курса на полной скорости. */
internal const val MAX_ELONGATION = 1.18f

/** Максимальный сдвиг носа по вертикали при резком развороте. */
internal const val MAX_PITCH_SHIFT = 0.12f

/**
 * Сдвиг половины спрайта по Y от тангажа.
 *
 * `+1` — нос клюёт вниз (передняя половина уходит вниз),
 * `-1` — нос задирается. Масштаб — доля высоты спрайта.
 *
 * Ноль при нулевом тангаже: без манёвра картинка не меняется вовсе.
 */
internal fun pitchShiftFor(pitchDegrees: Float, maxPitchDegrees: Float = 5f): Float {
    if (maxPitchDegrees <= 0f) return 0f
    val t = (pitchDegrees / maxPitchDegrees).coerceIn(-1f, 1f)
    return t * MAX_PITCH_SHIFT
}

/**
 * Растяжение вдоль курса от скорости.
 *
 * Стоящий корабль — 1.0 (без искажений), на максимальной скорости — [MAX_ELONGATION].
 * Это читается как «разгон» без анимации кадров.
 */
internal fun elongationForSpeed(speed: Float, maxSpeed: Float): Float {
    if (maxSpeed <= 0f) return 1f
    val t = (speed / maxSpeed).coerceIn(0f, 1f)
    return 1f + (MAX_ELONGATION - 1f) * t
}

/**
 * Рисует корабль с эффектом крена.
 *
 * @param bankDegrees крен: `> 0` — сжимается правая половина (корабль
 *   «уходит» влево), `< 0` — левая
 * @param headingDegrees курс, вокруг которого вращается весь спрайт
 */
internal fun DrawScope.drawShipSplitSquash(
    image: ImageBitmap,
    center: Offset,
    dstSize: Size,
    bankDegrees: Float,
    headingDegrees: Float,
    maxBankDegrees: Float = 16f,
    alpha: Float = 1f,
    elongation: Float = 1f,
    pitchDegrees: Float = 0f,
) {
    val w = dstSize.width
    val hRaw = dstSize.height
    // Растяжение вдоль курса: 1.0 — норма, > 1 — корабль «вытянулся» на разгоне.
    // Зажимаем, иначе при ошибочном значении спрайт вылезет из слота.
    val h = hRaw * elongation.coerceIn(0.5f, 2f)
    if (w <= 0f || h <= 0f) return

    // Малый крен — рисуем целиком: иначе шов на стыке половин заметен,
    // хотя визуально крена ещё нет.
    if (abs(bankDegrees) < MIN_BANK_FOR_SPLIT) {
        rotate(degrees = headingDegrees, pivot = center) {
            drawImage(
                image = image,
                dstOffset = IntOffset((center.x - w / 2f).toInt(), (center.y - h / 2f).toInt()),
                dstSize = IntSize(w.toInt(), h.toInt()),
                alpha = alpha,
            )
        }
        return
    }

    val squash = squashForBank(bankDegrees, maxBankDegrees)
    // Для положительного крена уходит правая половина.
    val rightFarther = bankDegrees > 0f
    val leftWidth = if (rightFarther) w / 2f else (w / 2f) * squash
    val rightWidth = if (rightFarther) (w / 2f) * squash else w / 2f
    val totalWidth = leftWidth + rightWidth

    rotate(degrees = headingDegrees, pivot = center) {
        // Держим габарит по центру: сжатая половина не должна «уводить»
        // весь корабль в сторону.
        val left = center.x - totalWidth / 2f
        val top = center.y - h / 2f
        val halfSrcW = image.width / 2

        // Тангаж: правый край (нос) и левый (корма) уходят по Y
        // в противоположные стороны — спрайт «клюёт носом».
        // Ноль — сдвига нет, обе половины на одной линии.
        val pitchPx = h * pitchShiftFor(pitchDegrees)
        val leftTop = top - pitchPx
        val rightTop = top + pitchPx

        // Левая половина: источник 0..halfSrcW.
        drawImage(
            image = image,
            srcOffset = IntOffset(0, 0),
            srcSize = IntSize(halfSrcW, image.height),
            dstOffset = IntOffset(left.toInt(), leftTop.toInt()),
            dstSize = IntSize(leftWidth.toInt().coerceAtLeast(1), h.toInt().coerceAtLeast(1)),
            alpha = alpha,
        )

        // Правая половина: источник halfSrcW..image.width.
        val rightX = left + leftWidth
        drawImage(
            image = image,
            srcOffset = IntOffset(halfSrcW, 0),
            srcSize = IntSize(image.width - halfSrcW, image.height),
            dstOffset = IntOffset(rightX.toInt(), rightTop.toInt()),
            dstSize = IntSize(
                rightWidth.toInt().coerceAtLeast(1),
                h.toInt().coerceAtLeast(1),
            ),
            alpha = alpha,
        )

        // Градиент на уходящей половине: она темнее у внешнего края.
        // Alpha растёт вместе с силой крена — при малом сжатии тень
        // почти не видна и не превращает корабль в серое пятно.
        val strength = ((abs(bankDegrees) / maxBankDegrees).coerceIn(0f, 1f)) * 0.45f
        if (strength > 0.01f) {
            val gradient = Brush.horizontalGradient(
                colors = listOf(
                    Color.Black.copy(alpha = strength),
                    Color.Transparent,
                ),
                startX = if (rightFarther) rightX + rightWidth else left,
                endX = if (rightFarther) rightX else left + leftWidth,
            )
            drawRect(
                brush = gradient,
                topLeft = Offset(if (rightFarther) rightX else left, top),
                size = Size(if (rightFarther) rightWidth else leftWidth, h),
            )
        }
    }
}
