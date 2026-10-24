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
 * Результат проекции: рёбра плюс вершины и габариты.
 *
 * Вершины и габариты нужны деталям чертежа (узлы, размерные линии,
 * осевые), поэтому `buildFrame` возвращает не только список отрезков —
 * иначе их пришлось бы считать второй раз с риском расхождения.
 */
internal data class WireFrame(
    val edges: List<Pair<Offset, Offset>>,
    /** Все вершины в координатах канваса — для «узлов» чертежа. */
    val vertices: List<Offset>,
    /** Габаритный прямоугольник модели на канвасе. */
    val minX: Float,
    val maxX: Float,
    val minY: Float,
    val maxY: Float,
) {
    val centerX: Float get() = (minX + maxX) / 2f
    val centerY: Float get() = (minY + maxY) / 2f
}

/**
 * Проецирует модель и вписывает её в квадрат [size] с полями [inset].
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
): WireFrame {
    if (model.vertices.isEmpty()) {
        return WireFrame(emptyList(), emptyList(), 0f, size, 0f, size)
    }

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

    val placed = flat.map(::place)
    return WireFrame(
        edges = model.edges.map { e -> placed[e.start] to placed[e.end] },
        vertices = placed,
        minX = placed.minOf { it.x },
        maxX = placed.maxOf { it.x },
        minY = placed.minOf { it.y },
        maxY = placed.maxOf { it.y },
    )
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
 * Модель по типу слота и тиру.
 *
 * Тир меняет **геометрию**, а не цвет: Mk1 — одна ствол, Mk2 — два, Mk3 —
 * три плюс радиаторные рёбра. Игрок видит разницу в силе прямо в сетке,
 * не открывая тултип.
 */
internal fun wireModel(type: SlotType, tier: Int = 1): WireModel {
    val t = tier.coerceIn(1, 3)
    val parts: List<Pair<List<Vertex3D>, List<Edge>>> = when (type) {
        // Пушка: корпус + N стволов + приклад
        SlotType.WEAPON -> buildList {
            add(box(0.45f, 0.30f, 0.30f, cx = -0.05f))
            // Стволы: 1 / 2 / 3, разнесены по вертикали симметрично
            val barrels = t
            for (i in 0 until barrels) {
                val offsetY = when (barrels) {
                    1 -> 0.05f
                    2 -> if (i == 0) 0.16f else -0.06f
                    else -> -0.14f + i * 0.14f
                }
                add(box(0.50f, 0.07f, 0.07f, cx = 0.70f, cy = offsetY))
            }
            add(box(0.16f, 0.20f, 0.20f, cx = -0.62f))
            // Радиаторные рёбра — только у Mk3
            if (t >= 3) {
                add(box(0.06f, 0.26f, 0.26f, cx = 0.18f))
                add(box(0.06f, 0.26f, 0.26f, cx = 0.34f))
            }
        }

        // Двигатель: корпус + N сопел
        SlotType.ENGINE -> buildList {
            add(box(0.42f, 0.42f, 0.42f))
            when (t) {
                1 -> add(box(0.55f, 0.55f, 0.16f, cz = -0.55f))
                2 -> {
                    add(box(0.30f, 0.30f, 0.14f, cx = -0.26f, cz = -0.55f))
                    add(box(0.30f, 0.30f, 0.14f, cx = 0.26f, cz = -0.55f))
                }
                else -> {
                    add(box(0.62f, 0.62f, 0.18f, cz = -0.55f))
                    // Кольца форсажа
                    add(ring(0.50f, cz = -0.80f))
                    add(ring(0.62f, cz = -0.55f))
                }
            }
        }

        // Щит: N колец в разных плоскостях
        SlotType.SHIELD, SlotType.SHIELD_SPECIAL -> buildList {
            add(ring(0.72f, cz = 0f))
            add(ring(0.48f, cz = 0f))
            if (t >= 2) add(ring(0.72f, cz = 0.42f))
            if (t >= 3) {
                add(ring(0.72f, cz = -0.42f))
                // Сферическая сетка: два меридиана
                add(ring(0.72f, cz = 0f, scaleX = 0.45f))
                add(ring(0.72f, cz = 0f, scaleY = 0.45f))
            }
        }

        // Реактор: куб + кольцо; выше тир — больше колец
        SlotType.REACTOR -> buildList {
            add(box(0.36f, 0.36f, 0.36f))
            add(ring(0.56f, cz = 0.44f))
            if (t >= 2) add(ring(0.56f, cz = -0.44f))
            if (t >= 3) add(ring(0.70f, cz = 0f))
        }

        // Корпус: блок; Mk2 — бронеплиты, Mk3 — башня
        SlotType.HULL -> buildList {
            add(box(0.78f, 0.26f, 0.32f))
            add(box(0.30f, 0.06f, 0.62f, cy = -0.26f))
            if (t >= 2) {
                add(box(0.12f, 0.24f, 0.36f, cx = -0.88f))
                add(box(0.12f, 0.24f, 0.36f, cx = 0.88f))
            }
            if (t >= 3) {
                add(box(0.26f, 0.24f, 0.26f, cy = 0.42f))
                add(ring(0.30f, cz = 0.58f))
            }
        }

        // Сканер: кольца + луч; выше тир — больше колец
        // Сканер: минималистичная антенна-радар — вертикальный штырь,
        // диск наверху и «усы». Без колец и вееров: на 48dp они сливаются
        // в пятно, а чертёж должен читаться моментом.
        SlotType.SCANNER -> buildList {
            val top = 0.62f
            // Штырь от основания до диска
            add(listOf(Vertex3D(0f, -0.62f, 0f), Vertex3D(0f, top, 0f)) to listOf(Edge(0, 1)))
            // Опорная плита
            add(box(0.22f, 0.04f, 0.22f, cy = -0.64f))
            // Диск — маленькое кольцо в плоскости XY
            add(ring(if (t == 1) 0.30f else 0.38f, cz = top, segments = 12))
            // Фокус в центре диска
            add(listOf(Vertex3D(0f, top, 0f), Vertex3D(0f, top + 0.16f, 0f)) to listOf(Edge(0, 1)))
            // Усы/приёмники: чем выше тир, тем больше
            if (t >= 2) {
                add(listOf(Vertex3D(-0.26f, top, 0f), Vertex3D(-0.42f, top - 0.14f, 0f)) to listOf(Edge(0, 1)))
                add(listOf(Vertex3D(0.26f, top, 0f), Vertex3D(0.42f, top - 0.14f, 0f)) to listOf(Edge(0, 1)))
            }
            if (t >= 3) {
                add(listOf(Vertex3D(-0.30f, top + 0.10f, 0f), Vertex3D(-0.48f, top + 0.22f, 0f)) to listOf(Edge(0, 1)))
                add(listOf(Vertex3D(0.30f, top + 0.10f, 0f), Vertex3D(0.48f, top + 0.22f, 0f)) to listOf(Edge(0, 1)))
            }
        }

        // Локатор: блок + антенна; выше тир — второе кольцо
        SlotType.LOCATOR -> buildList {
            add(box(0.24f, 0.24f, 0.40f))
            add(listOf(Vertex3D(0f, 0.40f, 0f), Vertex3D(0f, 0.92f, 0f)) to listOf(Edge(0, 1)))
            add(ring(0.18f, cz = 0.92f, segments = 10))
            if (t >= 2) add(ring(0.30f, cz = 0.60f, segments = 12))
            if (t >= 3) add(ring(0.42f, cz = 0.20f, segments = 14))
        }

        // Топливо: бак + обручи; выше тир — больше обручей
        SlotType.FUEL -> buildList {
            add(box(0.42f, 0.42f, 0.58f))
            add(ring(0.44f, cz = 0.28f))
            add(ring(0.44f, cz = -0.28f))
            if (t >= 2) add(ring(0.44f, cz = 0f))
            if (t >= 3) add(box(0.50f, 0.50f, 0.12f, cz = 0f))
        }

        // Карго: контейнер; выше тир — второй ярус
        SlotType.CARGO -> buildList {
            add(box(0.72f, 0.30f, 0.44f))
            add(box(0.76f, 0.04f, 0.48f, cy = 0.34f))
            if (t >= 2) add(box(0.72f, 0.30f, 0.44f, cz = -0.52f))
            if (t >= 3) add(box(0.72f, 0.30f, 0.44f, cz = 0.52f))
        }

        // Прочее
        SlotType.SPECIAL, SlotType.UTILITY -> buildList {
            add(box(0.40f, 0.40f, 0.40f))
            add(ring(0.54f, cz = 0.46f))
            if (t >= 2) add(ring(0.54f, cz = -0.46f))
        }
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
