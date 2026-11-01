package org.oncraft.ui.desktop.render

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Отсечение и уровни детализации для рендера космоса.
 *
 * ## Зачем
 *
 * Canvas на CPU тянет десятки кораблей с эффектами, но не сотни.
 * В стратегиях (Sins of a Solar Empire, Stellaris) проблему решают не
 * мощностью GPU, а тем, что **рисуют только то, что видно**, и только
 * с той детализацией, которую глаз различает на данном удалении.
 *
 * ## Два независимых механизма
 *
 * 1. **Куллинг** — корабль за пределами экрана не рисуется вовсе.
 * 2. **LOD** — корабль вдали рисуется точкой, а не спрайтом с эффектами.
 *
 * Оба работают в экранных координатах: мир уже спроецирован камерой,
 * и второй раз считать проекцию незачем.
 */

internal enum class ShipLod {
    /** Полный рендер: спрайт, тень, контровой свет, шлейф. */
    FULL,

    /** Только спрайт, без эффектов. */
    SPRITE,

    /** Точка цветом фракции — силуэт уже не различим. */
    DOT,
}

/**
 * Виден ли объект в viewport с учётом зума.
 *
 * ## Почему нужен zoom
 *
 * Экранные координаты уже умножены на масштаб камеры, но **радиус
 * объекта — нет**: при приближении корабль крупнее, и его край виден,
 * хотя центр ушёл за границу. Без поправки куллинг срезал бы видимые
 * объекты при `zoom > 1`.
 *
 * @param radiusPx радиус объекта в экранных пикселях (до зума)
 * @param zoom текущий масштаб камеры
 */
internal fun isVisibleOnScreen(
    screenX: Float,
    screenY: Float,
    widthPx: Float,
    heightPx: Float,
    radiusPx: Float = 0f,
    zoom: Float = 1f,
    margin: Float = LodConfig.CULL_MARGIN_PX,
): Boolean {
    val extra = margin + abs(radiusPx) * zoom.coerceIn(0.05f, 8f)
    return screenX >= -extra &&
        screenX <= widthPx + extra &&
        screenY >= -extra &&
        screenY <= heightPx + extra
}

/**
 * Уровень детализации с **гистерезисом**.
 *
 * @param previous предыдущий уровень этого объекта (`null` — первый кадр).
 *   Без него на границе уровня объект мерцал бы между двумя деталями:
 *   дистанция колеблется на пиксель — уровень меняется каждый кадр.
 */
internal fun lodFor(
    screenX: Float,
    screenY: Float,
    widthPx: Float,
    heightPx: Float,
    playerShipId: String,
    shipId: String,
    previous: ShipLod? = null,
): ShipLod {
    // Игрок всегда полный: единственный объект, чью детализацию заметит глаз.
    if (shipId == playerShipId) return ShipLod.FULL

    val dx = screenX - widthPx / 2f
    val dy = screenY - heightPx / 2f
    val dist = sqrt(dx * dx + dy * dy)

    // Разные пороги вверх и вниз: возврат требует заметного приближения.
    return when (previous) {
        ShipLod.DOT -> if (dist <= LodConfig.SPRITE_EXIT_PX) ShipLod.SPRITE else ShipLod.DOT
        ShipLod.SPRITE -> when {
            dist <= LodConfig.FULL_EXIT_PX -> ShipLod.FULL
            dist > LodConfig.SPRITE_ENTER_PX -> ShipLod.DOT
            else -> ShipLod.SPRITE
        }
        ShipLod.FULL -> if (dist > LodConfig.FULL_ENTER_PX) ShipLod.SPRITE else ShipLod.FULL
        null -> when {
            dist <= LodConfig.FULL_ENTER_PX -> ShipLod.FULL
            dist <= LodConfig.SPRITE_ENTER_PX -> ShipLod.SPRITE
            else -> ShipLod.DOT
        }
    }
}
