package org.oncraft.ui.desktop.theme

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke

/**
 * Детали инженерного чертежа поверх каркаса голограммы.
 *
 * ## Зачем
 *
 * Голый каркас читается как проволочный куб: он показывает форму, но не
 * выглядит как чертёж. На референсах объём создают не сами рёбра, а
 * **обвязка**: фоновая сетка, узлы в вершинах, размерные линии с засечками
 * и осевые штрихпунктиры.
 *
 * ## Бюджет кадров
 *
 * Всё это рисуется на каждом слоте 24-ячеечной сетки. Поэтому:
 * - сетка считается один раз на кадр с шагом в пикселях, а не в dp;
 * - пунктир считается через длину сегмента, а не `PathEffect` —
 *   `PathEffect.dashPathEffect` создаёт объект на каждый вызов;
 * - размерные линии и осевые — только при наведении, когда слот
 *   и так единственный активный.
 */

/** Шаг фоновой сетки в пикселях канваса. */
private const val GRID_STEP_PX = 10f
/** Прозрачность сетки: выше 0.08 линии начинают спорить с каркасом. */
private const val GRID_ALPHA = 0.05f

/**
 * Техническая сетка позади модели.
 *
 * Шаг фиксирован в **пикселях**, а не в долях слота: сетка должна выглядеть
 * одинаково на 48dp и 96dp, иначе на крупном слоте она превращается в редкие
 * полосы, а на мелком — в серую пелену.
 */
internal fun DrawScope.drawBlueprintGrid(color: Color) {
    val tone = color.copy(alpha = GRID_ALPHA)
    var x = 0f
    while (x <= size.width) {
        drawLine(tone, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
        x += GRID_STEP_PX
    }
    var y = 0f
    while (y <= size.height) {
        drawLine(tone, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
        y += GRID_STEP_PX
    }
}

/**
 * Узлы в вершинах — точки 1.6px.
 *
 * Без них стыки рёбер выглядят «склеенными»: на чертеже каждая вершина
 * читается отдельной точкой привязки.
 */
internal fun DrawScope.drawVertexDots(frame: WireFrame, color: Color, radiusPx: Float = 1.6f) {
    val tone = color.copy(alpha = 0.55f)
    frame.vertices.forEach { v ->
        // Вне канваса не рисуем: после поворота крайние вершины могут
        // выйти за слот, и точки повиснут на рамке.
        if (v.x < 0f || v.y < 0f || v.x > size.width || v.y > size.height) return@forEach
        drawCircle(tone, radius = radiusPx, center = v)
    }
}

/** Отрезок с засечками на концах — стандартная размерная линия. */
private fun DrawScope.dimensionLine(
    from: Offset,
    to: Offset,
    color: Color,
    tickPx: Float = 3f,
    strokePx: Float = 1f,
) {
    drawLine(color, from, to, strokeWidth = strokePx)
    val dx = to.x - from.x
    val dy = to.y - from.y
    val len = kotlin.math.sqrt(dx * dx + dy * dy).takeIf { it > 1e-3f } ?: return
    // Засечка — перпендикуляр к линии, длина фиксированная.
    val nx = -dy / len * tickPx
    val ny = dx / len * tickPx
    drawLine(color, Offset(from.x - nx, from.y - ny), Offset(from.x + nx, from.y + ny), strokePx)
    drawLine(color, Offset(to.x - nx, to.y - ny), Offset(to.x + nx, to.y + ny), strokePx)
}

/**
 * Габаритные размеры: горизонталь снизу, вертикаль слева.
 *
 * Рисуются только при наведении. На всех 24 слотах сразу они бы
 * превратили сетку в частокол линий.
 */
internal fun DrawScope.drawDimensions(frame: WireFrame, color: Color) {
    val tone = color.copy(alpha = 0.42f)
    val pad = 4f
    val y = (frame.maxY + pad).coerceAtMost(size.height - 1f)
    val x = (frame.minX - pad).coerceAtLeast(1f)

    // Горизонталь — ширина модели.
    dimensionLine(Offset(frame.minX, y), Offset(frame.maxX, y), tone)

    // Вертикаль — высота модели.
    dimensionLine(Offset(x, frame.minY), Offset(x, frame.maxY), tone)
}

/**
 * Осевые штрихпунктиры через центр фигуры.
 *
 * Пунктир считается вручную: `PathEffect` на каждый вызов создаёт объект,
 * а осевых две на слот и они перерисовываются каждый кадр.
 */
internal fun DrawScope.drawCenterlines(
    frame: WireFrame,
    color: Color,
    dashPx: Float = 6f,
    gapPx: Float = 4f,
) {
    val tone = color.copy(alpha = 0.30f)
    var x = 0f
    while (x < size.width) {
        drawLine(
            color = tone,
            start = Offset(x, frame.centerY),
            end = Offset((x + dashPx).coerceAtMost(size.width), frame.centerY),
            strokeWidth = 1f,
            cap = StrokeCap.Butt,
        )
        x += dashPx + gapPx
    }
    var y = 0f
    while (y < size.height) {
        drawLine(
            color = tone,
            start = Offset(frame.centerX, y),
            end = Offset(frame.centerX, (y + dashPx).coerceAtMost(size.height)),
            strokeWidth = 1f,
            cap = StrokeCap.Butt,
        )
        y += dashPx + gapPx
    }
}

/**
 * Полная обвязка чертежа для **активного** слота (наведение).
 *
 * Порядок важен: сетка → осевые → размерные → каркас → узлы. Каркас
 * должен перекрывать вспомогательные линии, иначе размерные засечки
 * «просвечивают» сквозь корпус.
 */
internal fun DrawScope.drawBlueprintDetails(frame: WireFrame, color: Color, includeDimensions: Boolean) {
    drawBlueprintGrid(color)
    drawCenterlines(frame, color)
    if (includeDimensions) drawDimensions(frame, color)
}

/** Пунктирный вариант ребра — для скрытых линий. */
internal fun DrawScope.drawDashedEdge(
    from: Offset,
    to: Offset,
    color: Color,
    strokePx: Float,
    dashPx: Float = 4f,
    gapPx: Float = 3f,
) {
    val dx = to.x - from.x
    val dy = to.y - from.y
    val len = kotlin.math.sqrt(dx * dx + dy * dy)
    if (len < 1e-3f) return
    val ux = dx / len
    val uy = dy / len
    var t = 0f
    while (t < len) {
        val end = (t + dashPx).coerceAtMost(len)
        drawLine(
            color = color,
            start = Offset(from.x + ux * t, from.y + uy * t),
            end = Offset(from.x + ux * end, from.y + uy * end),
            strokeWidth = strokePx,
            cap = StrokeCap.Butt,
        )
        t += dashPx + gapPx
    }
}

/** Не используется напрямую, но закрепляет контракт Stroke для будущих деталей. */
@Suppress("unused")
private val blueprintStroke = Stroke(width = 1f)
