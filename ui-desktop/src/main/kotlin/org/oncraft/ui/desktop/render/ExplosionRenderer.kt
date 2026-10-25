package org.oncraft.ui.desktop.render

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.min

/**
 * Анимация взрыва при уничтожении корабля.
 *
 * ## Источник кадров
 *
 * `content/assets/sprait/boom.png` — сетка 8×8, 1024×1024, то есть
 * 128×128 на кадр и 64 кадра всего. Сетка **проверена** по файлу,
 * а не предположена.
 *
 * ## Зачем fallback
 *
 * Если картинка не загрузилась (её переименовали, собрали без assets),
 * `drawImage` просто ничего не нарисует — игрок увидит, что корабль
 * исчез без взрыва, и решит, что игра сломалась. Расширяющийся круг
 * честно показывает момент смерти.
 *
 * ## Детерминизм
 *
 * Кадр считается от номера тика начала взрыва, а не от wall clock:
 * иначе при реплее (TD-230) взрыв проигрывался бы иначе.
 */

/** Имена ассетов: вынесены, чтобы тесты не расходились с кодом. */
internal object ExplosionAssets {
    const val SHEET_PATH = "sprait/boom.png"
    const val COLUMNS = 8
    const val ROWS = 8
}

/**
 * Длительность взрыва в тиках.
 *
 * При 30 тиках в секунду 1.2 секунды — это 36 тиков. На 64 кадра
 * выходит примерно 0.56 тика на кадр, то есть кадры сменяются чаще,
 * чем идёт тик: берём 1 тик на кадр и укладываемся в 64 кадра
 * (≈2.1 секунды). Медленнее, но без пропусков — взрыв из 64 кадров
 * за 0.5 секунды физически не разглядеть.
 */
internal object ExplosionTiming {
    const val TICKS_PER_FRAME = 1
    const val FRAME_COUNT = 64
    const val TOTAL_TICKS = TICKS_PER_FRAME * FRAME_COUNT
}

/**
 * Один взрыв в мире.
 *
 * @param startTick тик, на котором корабль погиб
 * @param x,y экранные координаты (уже спроецированные камерой)
 */
internal data class ExplosionInstance(
    val id: String,
    val x: Float,
    val y: Float,
    val startTick: Long,
    val sizePx: Float,
)

/** Прошло ли время жизни взрыва. */
internal fun ExplosionInstance.isFinished(tick: Long): Boolean =
    tick - startTick >= ExplosionTiming.TOTAL_TICKS

/**
 * Рисует взрыв на текущем тике.
 *
 * @return `true`, если взрыв ещё жив и был нарисован
 */
internal fun DrawScope.drawExplosion(
    explosion: ExplosionInstance,
    tick: Long,
    sheet: SpriteSheet?,
): Boolean {
    if (explosion.isFinished(tick)) return false
    val age = (tick - explosion.startTick).coerceAtLeast(0L)
    val frameIndex = (age / ExplosionTiming.TICKS_PER_FRAME).toInt()

    if (sheet == null || !sheet.isUsable) {
        drawExplosionFallback(explosion, age)
        return true
    }

    val (srcOffset, srcSize) = sheet.frameAt(frameIndex)
    val half = explosion.sizePx / 2f
    drawImage(
        image = sheet.image,
        srcOffset = srcOffset,
        srcSize = srcSize,
        dstOffset = IntOffset(
            (explosion.x - half).toInt(),
            (explosion.y - half).toInt(),
        ),
        dstSize = IntSize(explosion.sizePx.toInt(), explosion.sizePx.toInt()),
    )
    return true
}

/**
 * Заглушка взрыва: расширяющееся и тускнеющее кольцо.
 *
 * Прогресс берётся из того же `age`, поэтому заглушка детерминирована
 * так же, как настоящая анимация.
 */
private fun DrawScope.drawExplosionFallback(explosion: ExplosionInstance, age: Long) {
    val progress = (age.toFloat() / ExplosionTiming.TOTAL_TICKS).coerceIn(0f, 1f)
    val maxRadius = explosion.sizePx * 0.5f
    val radius = maxRadius * (0.25f + 0.75f * progress)
    val alpha = (1f - progress).coerceIn(0f, 1f)

    // Ядро светлее и меньше — на фоне звёзд читается как вспышка.
    drawCircle(
        color = Color(0xFFFFE082).copy(alpha = alpha * 0.85f),
        radius = radius * 0.55f,
        center = Offset(explosion.x, explosion.y),
    )
    drawCircle(
        color = Color(0xFFFF7043).copy(alpha = alpha * 0.55f),
        radius = radius,
        center = Offset(explosion.x, explosion.y),
        style = androidx.compose.ui.graphics.drawscope.Stroke(
            width = min(3f, radius * 0.15f),
        ),
    )
}

/**
 * Загружает спрайт-лист взрыва из assets.
 *
 * Возвращает `null`, если файла нет — вызывающий обязан переключиться
 * на [drawExplosionFallback] (это делает [drawExplosion]).
 */
internal fun loadExplosionSheet(loader: (String) -> ImageBitmap?): SpriteSheet? {
    val image = loader(ExplosionAssets.SHEET_PATH) ?: return null
    val sheet = SpriteSheet(image, ExplosionAssets.COLUMNS, ExplosionAssets.ROWS)
    if (!sheet.isUsable) {
        System.err.println(
            "[explosion] лист ${ExplosionAssets.SHEET_PATH} не делится на " +
                "${ExplosionAssets.COLUMNS}x${ExplosionAssets.ROWS}: " +
                "${image.width}x${image.height}",
        )
        return null
    }
    return sheet
}
