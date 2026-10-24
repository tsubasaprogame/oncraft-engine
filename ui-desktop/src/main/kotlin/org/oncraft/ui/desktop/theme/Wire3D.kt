package org.oncraft.ui.desktop.theme

import androidx.compose.ui.geometry.Offset
import org.oncraft.entity.model.SlotType
import kotlin.math.cos
import kotlin.math.sin

/**
 * Мини-3D движок для голограмм: вершины, рёбра, поворот, перспектива.
 *
 * ## Почему не изометрия и не `rotationY`
 *
 * Изометрия с жёсткими линиями даёт объём только в статике — при взгляде
 * под другим углом фигура «не крутится». `Modifier.rotationY` на Desktop
 * менял силуэт меньше чем на 5% и читался как «ничего не произошло».
 *
 * Здесь модель настоящая: вершины в 3D, честный поворот матрицей, честная
 * перспектива. Ближние рёбра растягиваются, дальние сжимаются — это видно
 * даже на маленькой иконке.
 *
 * ## Система координат
 *
 * Модель центрирована в нуле, `x` вправо, `y` вверх, `z` **на нас**
 * (к камере). Камера стоит на `+z` и смотрит в `-z`, поэтому делим
 * на `cameraDistance + z`.
 */
internal data class Vertex3D(val x: Float, val y: Float, val z: Float)

/** Ребро — индексы двух вершин в списке модели. */
internal data class Edge(val start: Int, val end: Int)

/** Готовая модель: вершины и то, какие из них соединять. */
internal data class WireModel(
    val vertices: List<Vertex3D>,
    val edges: List<Edge>,
)

/**
 * Поворот вокруг оси Y на угол [angleRad].
 *
 * Используется стандартная матрица:
 * ```
 * x' = x·cos − z·sin
 * z' = x·sin + z·cos
 * ```
 * `y` не меняется — вращаем «карусель», а не кувырок.
 */
internal fun rotateY(v: Vertex3D, angleRad: Float): Vertex3D {
    val c = cos(angleRad)
    val s = sin(angleRad)
    return Vertex3D(
        x = v.x * c - v.z * s,
        y = v.y,
        z = v.x * s + v.z * c,
    )
}

/**
 * Перспективная проекция на плоскость экрана.
 *
 * `perspective = d / (d − z)`: камера стоит на `+d` и смотрит в `−z`,
 * поэтому вершина с `z > 0` ближе к ней и получает коэффициент больше
 * единицы — рисуется крупнее.
 *
 * Знак важен: при `d / (d + z)` ближние вершины уменьшались, и объект
 * выглядел вывернутым наизнанку.
 *
 * `y` инвертируется: на экране ось Y растёт вниз.
 */
internal fun project(v: Vertex3D, cameraDistance: Float): Offset {
    val perspective = cameraDistance / (cameraDistance - v.z)
    return Offset(v.x * perspective, -v.y * perspective)
}

/**
 * Проецирует всю модель и вписывает её в квадрат [size] с полями [inset].
 *
 * Масштаб считается **по факту** после поворота: иначе при вращении фигура
 * вылезала бы за слот или болталась крошкой в центре. Пересчёт на каждый
 * кадр дёшев — вершин два-три десятка.
 */
internal fun buildFrame(
    model: WireModel,
    angleRad: Float,
    size: Float,
    inset: Float = 0.10f,
): List<Pair<Offset, Offset>> {
    if (model.vertices.isEmpty()) return emptyList()

    val rotated = model.vertices.map { rotateY(it, angleRad) }
    val flat = rotated.map { project(it, cameraDistance = 3.2f) }

    val minX = flat.minOf { it.x }
    val maxX = flat.maxOf { it.x }
    val minY = flat.minOf { it.y }
    val maxY = flat.maxOf { it.y }

    val spanX = (maxX - minX).takeIf { it > 1e-4f } ?: 1f
    val spanY = (maxY - minY).takeIf { it > 1e-4f } ?: 1f
    val usable = size * (1f - inset * 2f)
    // scale общий по обеим осям: иначе пропорции модели исказятся.
    val scale = minOf(usable / spanX, usable / spanY)

    val centerX = size / 2f
    val centerY = size / 2f
    val midX = (minX + maxX) / 2f
    val midY = (minY + maxY) / 2f

    fun place(p: Offset) = Offset(
        centerX + (p.x - midX) * scale,
        centerY + (p.y - midY) * scale,
    )

    return model.edges.map { e -> place(flat[e.start]) to place(flat[e.end]) }
}

// --- сборка моделей ---

/** 8 вершин единичного параллелепипеда + 12 рёбер. */
private fun box(
    hx: Float, hy: Float, hz: Float,
    cx: Float = 0f, cy: Float = 0f, cz: Float = 0f,
): Pair<List<Vertex3D>, List<Edge>> {
    val v = listOf(
        Vertex3D(cx - hx, cy - hy, cz - hz),
        Vertex3D(cx + hx, cy - hy, cz - hz),
        Vertex3D(cx + hx, cy + hy, cz - hz),
        Vertex3D(cx - hx, cy + hy, cz - hz),
        Vertex3D(cx - hx, cy - hy, cz + hz),
        Vertex3D(cx + hx, cy - hy, cz + hz),
        Vertex3D(cx + hx, cy + hy, cz + hz),
        Vertex3D(cx - hx, cy + hy, cz + hz),
    )
    val e = listOf(
        // Задняя грань
        0 to 1, 1 to 2, 2 to 3, 3 to 0,
        // Передняя грань
        4 to 5, 5 to 6, 6 to 7, 7 to 4,
        // Стойки
        0 to 4, 1 to 5, 2 to 6, 3 to 7,
    ).map { (a, b) -> Edge(a, b) }
    return v to e
}

/** Кольцо в плоскости XY на высоте [cz]; соединяет вершины по кругу. */
private fun ring(
    radius: Float, cz: Float,
    segments: Int = 16,
    scaleX: Float = 1f, scaleY: Float = 1f,
): Pair<List<Vertex3D>, List<Edge>> {
    val v = (0 until segments).map { i ->
        val t = (Math.PI * 2 * i / segments)
        Vertex3D(
            (cos(t) * radius * scaleX).toFloat(),
            (sin(t) * radius * scaleY).toFloat(),
            cz,
        )
    }
    val e = (0 until segments).map { i -> Edge(i, (i + 1) % segments) }
    return v to e
}

/**
 * Модель по типу слота.
 *
 * Детали намеренно крупные: на 96dp слот читает шесть-восемь рёбер,
 * а не двадцать. Мелкая геометрия сливается в пятно при 1dp-штрихе.
 */
internal fun wireModel(type: SlotType): WireModel {
    val parts: List<Pair<List<Vertex3D>, List<Edge>>> = when (type) {
        // Пушка: корпус + ствол вперёд + приклад назад
        SlotType.WEAPON -> listOf(
            box(0.45f, 0.30f, 0.30f, cx = -0.05f),
            box(0.50f, 0.09f, 0.09f, cx = 0.70f, cy = 0.05f),
            box(0.16f, 0.20f, 0.20f, cx = -0.62f),
        )

        // Двигатель: корпус + раструб сопла шире сзади
        SlotType.ENGINE -> listOf(
            box(0.42f, 0.42f, 0.42f),
            box(0.55f, 0.55f, 0.16f, cz = -0.55f),
        )

        // Щит: три кольца вокруг оси
        SlotType.SHIELD, SlotType.SHIELD_SPECIAL -> listOf(
            ring(0.72f, cz = 0f),
            ring(0.48f, cz = 0f),
            ring(0.72f, cz = 0.42f),
            ring(0.72f, cz = -0.42f),
        )

        // Реактор: центральный куб + кольцо сверху
        SlotType.REACTOR -> listOf(
            box(0.36f, 0.36f, 0.36f),
            ring(0.56f, cz = 0.44f),
        )

        // Корпус корабля: вытянутый блок + «крыло» снизу
        SlotType.HULL -> listOf(
            box(0.78f, 0.26f, 0.32f),
            box(0.30f, 0.06f, 0.62f, cy = -0.26f),
        )

        // Сканер: плоскость радара + луч к краю
        SlotType.SCANNER -> listOf(
            ring(0.76f, cz = 0f),
            ring(0.44f, cz = 0f),
            listOf(Vertex3D(-0.7f, 0f, 0f), Vertex3D(0.7f, 0f, 0f)) to
                listOf(Edge(0, 1)),
        )

        // Локатор: высокий тонкий блок + антенна
        SlotType.LOCATOR -> listOf(
            box(0.24f, 0.24f, 0.40f),
            listOf(Vertex3D(0f, 0.40f, 0f), Vertex3D(0f, 0.92f, 0f)) to listOf(Edge(0, 1)),
            ring(0.18f, cz = 0.92f, segments = 10),
        )

        // Топливо: бак + два обруча
        SlotType.FUEL -> listOf(
            box(0.42f, 0.42f, 0.58f),
            ring(0.44f, cz = 0.28f),
            ring(0.44f, cz = -0.28f),
        )

        // Карго: широкий низкий контейнер
        SlotType.CARGO -> listOf(
            box(0.72f, 0.30f, 0.44f),
            box(0.76f, 0.04f, 0.48f, cy = 0.34f),
        )

        // Прочее
        SlotType.SPECIAL, SlotType.UTILITY -> listOf(
            box(0.40f, 0.40f, 0.40f),
            ring(0.54f, cz = 0.46f),
        )
    }

    // Склеиваем части со сдвигом индексов рёбер
    val vertices = mutableListOf<Vertex3D>()
    val edges = mutableListOf<Edge>()
    parts.forEach { (vs, es) ->
        val base = vertices.size
        vertices += vs
        es.forEach { e -> edges += Edge(base + e.start, base + e.end) }
    }
    return WireModel(vertices, edges)
}
