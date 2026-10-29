package org.oncraft.ui.desktop.theme

import kotlin.math.cos
import kotlin.math.sin

/**
 * Летящая оторванная деталь — визуальный след события `ModuleDestroyedEvent`.
 *
 * ## Почему сид, а не `Random`
 *
 * Разлёт видят все: хост, гость и реплей. Если направление считать
 * от `Random`, у двух игроков одна и та же пушка улетит в разные
 * стороны, а в записи это будет выглядеть как «деталь не оторвалась».
 * Поэтому направление — хеш от `(tick, shipId, slotIndex)`: те же числа
 * всегда дают тот же полёт.
 *
 * Тот же приём, что у ветра в «Бомбере» и у `ROLL_RANDOM`.
 */
internal data class Debris(
    val slotIndex: Int,
    /** Смещение от места крепления, в долях габарита корабля. */
    val dx: Float,
    val dy: Float,
    /** Непрозрачность `0..1`: деталь гаснет перед исчезновением. */
    val alpha: Float,
)

/** Сколько тиков деталь видна. */
internal const val DEBRIS_LIFETIME_TICKS = 30L

/**
 * Ограничение на число отслеживаемых обломков.
 *
 * Без него длинный бой накопил бы тысячи записей: `pruneDebris`
 * вызывается на тик, но забить список можно быстрее.
 */
const val MAX_TRACKED_DEBRIS = 32

/**
 * Начало полёта детали — место и момент отрыва.
 *
 * Хранится в UI, а не в домене: `SystemSession` не должен знать
 * про анимацию. Источник данных — `ModuleDestroyedEvent`.
 */
data class DebrisFlight(
    val shipId: String,
    val slotIndex: Int,
    val destroyedAt: Long,
)

/** Максимальный разлёт от места крепления. */
internal const val DEBRIS_MAX_DRIFT = 0.8f

/**
 * Направление разлёта по сиду — детерминированно.
 *
 * @return угол в радианах, `0..2π`
 */
internal fun debrisAngle(tick: Long, shipId: String, slotIndex: Int): Float {
    // Смешиваем так же, как в других местах проекта: простое XOR —
    // без `hashCode()`, который может отличаться между рантаймами.
    var h = tick * 31L + slotIndex * 131L
    shipId.forEach { ch -> h = h * 31L + ch.code }
    val normalized = ((h % 6283L) + 6283L) % 6283L
    return normalized / 1000f
}

/**
 * Состояние разлёта на текущем тике или `null`, если деталь уже улетела.
 *
 * @param destroyedAt тик отрыва (из `ModuleDestroyedEvent.tick`)
 * @param nowTick текущий тик мира
 */
internal fun debrisAt(
    destroyedAt: Long,
    nowTick: Long,
    shipId: String,
    slotIndex: Int,
): Debris? {
    val elapsed = nowTick - destroyedAt
    if (elapsed < 0) return null
    if (elapsed >= DEBRIS_LIFETIME_TICKS) return null

    val t = elapsed.toFloat() / DEBRIS_LIFETIME_TICKS
    val angle = debrisAngle(destroyedAt, shipId, slotIndex)
    // Разлёт замедляется к концу: `sqrt` вместо линейного — деталь
    // «отлетает и тормозит», а не едет равномерно.
    val drift = DEBRIS_MAX_DRIFT * kotlin.math.sqrt(t)
    return Debris(
        slotIndex = slotIndex,
        dx = cos(angle) * drift,
        dy = sin(angle) * drift,
        // Гаснет только во второй половине полёта: иначе деталь
        // почти не видно в самый заметный момент.
        alpha = if (t < 0.5f) 1f else (1f - (t - 0.5f) * 2f).coerceIn(0f, 1f),
    )
}
