package org.oncraft.ui.desktop.render

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import org.oncraft.ui.desktop.theme.buildFrame
import org.oncraft.ui.desktop.theme.wireModel
import org.oncraft.entity.model.SlotType
import kotlin.math.sin

/**
 * Обломки на базе того же `Wire3D`, что рисует голограммы в магазине.
 *
 * ## Почему не новый движок
 *
 * `LootDrop` уже существовал (TD-22c): в нём лежат предметы, координаты и
 * `originShipId`. Не хватало только визуала — и второй движок для этого
 * был бы лишним слоем. `buildFrame` поворачивает меш, проецирует и
 * вписывает в квадрат — ровно то, что нужно обломку.
 *
 * ## Детерминизм
 *
 * Угол вращения считается от **тика**, а не от системных часов: иначе
 * реплей (TD-230) показывал бы другую картинку.
 */

/** Уровни детализации обломка. */
internal enum class DebrisLod { FRAME, DOT }

/**
 * Уровень детализации обломка по дистанции до центра экрана.
 *
 * Пороги ниже, чем у кораблей: обломок — мелкий предмет, его силуэт
 * перестаёт читаться раньше.
 */
internal fun debrisLodFor(distPx: Float): DebrisLod =
    if (distPx <= 400f) DebrisLod.FRAME else DebrisLod.DOT

/**
 * Рисует один обломок.
 *
 * @param screenPos центр на экране
 * @param tick игровой тик — задаёт угол вращения
 * @param type тип первого выпавшего модуля, чтобы силуэт был осмысленным
 * @param tier тир модуля
 * @param sizePx сторона квадрата, в который вписывается каркас
 * @param color цвет линий (по редкости предмета)
 */
internal fun DrawScope.drawDebris(
    screenPos: Offset,
    tick: Long,
    type: SlotType,
    tier: Int,
    sizePx: Float,
    color: Color,
    lod: DebrisLod = DebrisLod.FRAME,
) {
    if (sizePx <= 0.5f) return

    // Медленное вращение: обломок не должен «крутиться как юла».
    val angle = ((tick % 720L) / 720f * (2.0 * Math.PI)).toFloat()

    if (lod == DebrisLod.DOT) {
        drawCircle(color = color.copy(alpha = 0.85f), radius = 1.6f, center = screenPos)
        return
    }

    val model = wireModel(type, tier)
    val frame = buildFrame(model, angleRad = angle, size = sizePx, inset = 0.12f)
    val topLeft = Offset(screenPos.x - sizePx / 2f, screenPos.y - sizePx / 2f)
    val stroke = Stroke(width = 1f)

    frame.edges.forEach { (a, b) ->
        drawLine(
            color = color.copy(alpha = 0.75f),
            start = topLeft + a,
            end = topLeft + b,
            strokeWidth = stroke.width,
        )
    }
}

/**
 * Пульсация обломка — лёгкое дыхание, чтобы космос не выглядел мёртвым.
 *
 * Считается от тика, поэтому детерминирована. Возвращает цвет с
 * изменённой альфой.
 */
internal fun debrisGlow(tick: Long, base: Color): Color {
    val phase = (tick % 180L) / 180f
    val pulse = 0.55f + 0.45f * (0.5f + 0.5f * sin(phase * 2.0 * Math.PI).toFloat())
    return base.copy(alpha = base.alpha * pulse)
}
