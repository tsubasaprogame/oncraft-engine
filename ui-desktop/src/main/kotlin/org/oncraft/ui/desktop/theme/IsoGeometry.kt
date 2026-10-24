package org.oncraft.ui.desktop.theme

import androidx.compose.ui.geometry.Offset
import kotlin.math.cos
import kotlin.math.sin

/**
 * Изометрическая проекция 3D-точки на 2D-канвас.
 *
 * ## Зачем изометрия, а не `rotationY`
 *
 * Реальный поворот по Y на Desktop-рендере меняет силуэт меньше чем на 5%
 * и читается как «ничего не произошло». Сжатие по `scaleX` тоже даёт
 * плоскую картинку. Изометрия честно показывает три грани блока — объём
 * виден в статике, без единого кадра анимации.
 *
 * ## Формула
 *
 * Стандартная 2:1 изометрия (угол 30°):
 * ```
 * isoX = (x − y) · cos30
 * isoY = (x + y) · sin30 − z
 * ```
 * Ось `z` направлена **вверх** по экрану, поэтому вычитается.
 *
 * Координаты на входе — в условных единицах модели (примерно −1..1),
 * на выходе — те же единицы; масштабирование делает вызывающий.
 */
internal fun iso(x: Float, y: Float, z: Float = 0f): Offset {
    val a = Math.toRadians(30.0)
    val c = cos(a).toFloat()
    val s = sin(a).toFloat()
    return Offset((x - y) * c, (x + y) * s - z)
}

/**
 * Изометрический параллелепипед: 12 рёбер между 8 вершинами.
 *
 * Вершины задаются центром `(cx, cy, cz)` и половинами размеров.
 * Рисуются **все** рёбра, включая невидимые: это чертёж-голограмма,
 * а не фотореалистичная модель — просвечивающий каркас здесь уместнее
 * и проще, чем отсечение задних граней.
 */
internal fun isoBox(
    cx: Float, cy: Float, cz: Float,
    hx: Float, hy: Float, hz: Float,
): List<Pair<Offset, Offset>> {
    // 8 вершин: индекс = биты (x, y, z)
    val v = Array(8) { i ->
        val sx = if (i and 1 != 0) 1f else -1f
        val sy = if (i and 2 != 0) 1f else -1f
        val sz = if (i and 4 != 0) 1f else -1f
        iso(cx + sx * hx, cy + sy * hy, cz + sz * hz)
    }
    // Рёбра: меняем по одной координате
    val edges = listOf(
        0 to 1, 0 to 2, 0 to 4,
        1 to 3, 1 to 5,
        2 to 3, 2 to 6,
        3 to 7,
        4 to 5, 4 to 6,
        5 to 7,
        6 to 7,
    )
    return edges.map { (a, b) -> v[a] to v[b] }
}

/**
 * Изометрический эллипс в плоскости XY — проекция окружности на «пол».
 *
 * @param rx радиус по X, `ry` по Y, `cz` высота центра
 * @param segments число отрезков; 24 даёт гладкую линию при 1dp-штрихе
 */
internal fun isoEllipse(
    cx: Float, cy: Float, cz: Float,
    rx: Float, ry: Float,
    segments: Int = 24,
): List<Pair<Offset, Offset>> {
    val pts = (0..segments).map { i ->
        val t = (Math.PI * 2 * i / segments)
        iso(cx + (cos(t) * rx).toFloat(), cy + (sin(t) * ry).toFloat(), cz)
    }
    return pts.zipWithNext()
}

/**
 * Усечённый конус (сопло) — два эллипса и соединяющие их образующие.
 *
 * @param r0 радиус у корпуса, `r1` у выхода — сопло расширяется
 */
internal fun isoCone(
    cx: Float, cy: Float, cz: Float,
    r0: Float, r1: Float, length: Float,
    segments: Int = 20,
): List<Pair<Offset, Offset>> {
    val out = mutableListOf<Pair<Offset, Offset>>()

    // Два кольца
    out += isoEllipse(cx, cy, cz, r0, r0, segments)
    out += isoEllipse(cx, cy, cz - length, r1, r1, segments)

    // Образующие: достаточно четырёх, чтобы читался конус
    val ribs = listOf(0.0, Math.PI / 2, Math.PI, Math.PI * 1.5)
    ribs.forEach { t ->
        val ax = cx + (cos(t) * r0).toFloat()
        val ay = cy + (sin(t) * r0).toFloat()
        val bx = cx + (cos(t) * r1).toFloat()
        val by = cy + (sin(t) * r1).toFloat()
        out += iso(ax, ay, cz) to iso(bx, by, cz - length)
    }
    return out
}
