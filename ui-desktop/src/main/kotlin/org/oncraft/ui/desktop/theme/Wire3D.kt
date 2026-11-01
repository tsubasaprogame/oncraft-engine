package org.oncraft.ui.desktop.theme

import androidx.compose.ui.geometry.Offset
import org.oncraft.entity.model.SlotType
import kotlin.math.PI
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

/**
 * ACTIVITY Фаза 6: грань — замкнутый контур вершин, который **заливается**.
 *
 * ## Почему рёбра не дают граней
 *
 * У куба 12 рёбер и 6 граней. По графу рёбер нельзя понять, какие четыре
 * образуют грань: циклов в кубе много, и большинство из них — не грани.
 * Поэтому грани описываются явно там, где вершины строятся,
 * и модель передаёт их вместе с рёбрами.
 *
 * ## Зачем [normal], если она меняется при повороте
 *
 * Нормаль здесь — **в системе координат модели**. Используется как база
 * для backface culling и flat shading: после `rotateY` она поворачивается
 * той же матрицей, что и вершины. Считать её каждый кадр из рёбер
 * значило бы делать ту же работу заново.
 */
internal data class Face(
    val vertices: List<Int>,
    val normal: Vertex3D,
)

/** Готовая модель: вершины, рёбра и грани для заливки. */
internal data class WireModel(
    val vertices: List<Vertex3D>,
    val edges: List<Edge>,
    /**
     * Грани для заливки. Пусто у моделей, где заливка не нужна.
     *
     * Дефолт пустой намеренно: старые вызовы `WireModel(v, e)`
     * продолжают компилироваться и работать как раньше.
     */
    val faces: List<Face> = emptyList(),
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
 * Поворот вокруг X — наклон «сверху-снизу».
 *
 * Нужен только мышиному вращению в песочнице. Применяется **после**
 * [rotateY], чтобы перетаскивание мышью читалось как естественное
 * вращение шара, а не как раздельные оси.
 */
internal fun rotateX(v: Vertex3D, angleRad: Float): Vertex3D {
    if (angleRad == 0f) return v
    val c = cos(angleRad)
    val s = sin(angleRad)
    return Vertex3D(
        x = v.x,
        y = v.y * c - v.z * s,
        z = v.y * s + v.z * c,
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
    /**
     * ACTIVITY Фаза 6: грани для заливки в координатах канваса.
     *
     * Уже отсеяны по обращению и отсортированы от дальних к ближним,
     * поэтому рендер может рисовать их подряд без дополнительной логики.
     */
    val faces: List<FaceDraw> = emptyList(),
) {
    val centerX: Float get() = (minX + maxX) / 2f
    val centerY: Float get() = (minY + maxY) / 2f
}

/**
 * Грань в координатах канваса: точки + нормаль.
 *
 * Нормаль в 3D (не только `z`) нужна для раскраски и плоского
 * затенения: цвет зависит от направления света, а не от глубины.
 */
internal data class FaceDraw(
    val points: List<Offset>,
    val normal: Vertex3D,
    /** Средняя глубина грани — по ней идёт painter's algorithm. */
    val depth: Float = 0f,
)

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
    /**
     * Наклон по X — для мышиного вращения в песочнице.
     * 0 — вид строго по горизонтали, как было до появления мыши.
     */
    tiltRad: Float = 0f,
): WireFrame {
    if (model.vertices.isEmpty()) {
        return WireFrame(emptyList(), emptyList(), 0f, size, 0f, size)
    }

    val rotated = model.vertices.map { rotateX(rotateY(it, angleRad), tiltRad) }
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

    // ACTIVITY Фаза 6: грани в координатах канваса.
    //
    // 1. Нормаль поворачивается той же матрицей, что и вершины.
    // 2. Backface culling: камера на +z смотрит в −z, поэтому лицевая
    //    грань имеет normal.z > 0 (знак обратен привычному — проверять
    //    на кубе, иначе рисуется изнанка).
    // 3. Painter's algorithm: от дальних к ближним по средней z.
    val rotatedFaces = model.faces.map { face ->
            val normal = rotateX(rotateY(face.normal, angleRad), tiltRad)
        val pts = face.vertices.map { placed[it] }
        val avgZ = face.vertices.map { rotated[it].z }.average().toFloat()
        Triple(pts, normal, avgZ)
    }
        // Полуоткрытый интервал: грань ровно в плоскости обзора
        // (normal.z == 0) не отбрасывается. Строгое `> 0` у куба
        // при нулевом угле оставляло одну грань вместо трёх.
        .filter { (_, normal, _) -> normal.z >= -1e-4f }
        .sortedBy { (_, _, avgZ) -> avgZ }
        .map { (pts, normal, avgZ) -> FaceDraw(pts, normal, avgZ) }

    return WireFrame(
        edges = model.edges.map { e -> placed[e.start] to placed[e.end] },
        vertices = placed,
        minX = placed.minOf { it.x },
        maxX = placed.maxOf { it.x },
        minY = placed.minOf { it.y },
        maxY = placed.maxOf { it.y },
        faces = rotatedFaces,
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

    // ACTIVITY Фаза 6: грани куба.
    //
    // Вершины УЖЕ сгруппированы по четыре: 0-3 задняя, 4-7 передняя.
    // Обход по часовой стрелке, если смотреть на грань СНАРУЖИ —
    // так нормаль смотрит наружу, и `flat shading` не выворачивается.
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

// --- расширенный словарь примитивов ---

/**
 * Ось, вдоль которой строится объёмное тело.
 *
 * Направление вынесено в enum, а не в три разные функции: иначе
 * `cylinderX`/`cylinderY`/`cylinderZ` размножают логику колец и
 * образующих в трёх копиях, которые потом расходятся.
 */
private enum class Axis { X, Y, Z }

/**
 * Кольцо в плоскости, перпендикулярной оси [axis], на высоте [at] по этой оси.
 *
 * `segments` зажимается минимум в 3: при 0 — деление на ноль и `NaN`
 * в координатах, при 1–2 — вырожденная фигура. Сейчас все вызовы
 * в `wireModel` безопасны, но примитивы — переиспользуемая утилита:
 * когда их начнут кормить данными из контента (масса, hp, энергия),
 * guard спасёт от падения рендера.
 */
private fun ringOn(
    axis: Axis,
    at: Float,
    radius: Float,
    cx: Float = 0f,
    cy: Float = 0f,
    cz: Float = 0f,
    segments: Int = 12,
): List<Vertex3D> = (0 until segments.coerceAtLeast(3)).map { i ->
    val n = segments.coerceAtLeast(3)
    val t = Math.PI * 2 * i / n
    // Отрицательный радиус — ошибка вызывающего; зажимаем в 0, но не даём
    // кольцу вывернуться наизнанку.
    val r = radius.coerceAtLeast(0f)
    val a = (cos(t) * r).toFloat()
    val b = (sin(t) * r).toFloat()
    when (axis) {
        Axis.Z -> Vertex3D(cx + a, cy + b, cz + at)
        Axis.Y -> Vertex3D(cx + a, cy + at, cz + b)
        Axis.X -> Vertex3D(cx + at, cy + a, cz + b)
    }
}

/** Замкнутые рёбра кольца из [segments] вершин, начинающихся с [base]. */
private fun ringEdges(base: Int, segments: Int): List<Edge> {
    val n = segments.coerceAtLeast(3)
    return (0 until n).map { i -> Edge(base + i, base + (i + 1) % n) }
}

/**
 * Круговой цилиндр: два кольца и связки между ними.
 *
 * Образующих ровно [spokes], а не [segments]: двенадцать продольных линий
 * на 48dp сливаются в заливку. Четырёх хватает, чтобы объём читался, и
 * дальше добавляют детали (`ribs`), а не шум.
 */
private fun cylinder(
    radius: Float,
    length: Float,
    axis: Axis = Axis.Z,
    cx: Float = 0f, cy: Float = 0f, cz: Float = 0f,
    segments: Int = 12,
    spokes: Int = 4,
): Pair<List<Vertex3D>, List<Edge>> {
    val half = length / 2f
    val back = ringOn(axis, -half, radius, cx, cy, cz, segments)
    val front = ringOn(axis, half, radius, cx, cy, cz, segments)
    val v = back + front
    val e = mutableListOf<Edge>()
    e += ringEdges(0, segments)
    e += ringEdges(segments, segments)
    // `spokes` — не только делитель, но и шаг по кольцу; при 0 — деление на ноль.
    val n = segments.coerceAtLeast(3)
    val sp = spokes.coerceIn(1, n)
    repeat(sp) { i ->
        val idx = (i * n / sp) % n
        e += Edge(idx, n + idx)
    }
    return v to e
}

/**
 * Усечённый конус — раструб сопла.
 *
 * Именно его не хватало: сопло из `box` всегда выглядело обрубком.
 * Два кольца разного радиуса плюс образующие.
 */
private fun cone(
    r0: Float, r1: Float, length: Float,
    axis: Axis = Axis.Z,
    cx: Float = 0f, cy: Float = 0f, cz: Float = 0f,
    segments: Int = 12,
    spokes: Int = 4,
): Pair<List<Vertex3D>, List<Edge>> {
    val half = length / 2f
    val wide = ringOn(axis, -half, r0, cx, cy, cz, segments)
    val narrow = ringOn(axis, half, r1, cx, cy, cz, segments)
    val v = wide + narrow
    val e = mutableListOf<Edge>()
    e += ringEdges(0, segments)
    e += ringEdges(segments, segments)
    val n = segments.coerceAtLeast(3)
    val sp = spokes.coerceIn(1, n)
    repeat(sp) { i ->
        val idx = (i * n / sp) % n
        e += Edge(idx, n + idx)
    }
    return v to e
}

/**
 * Стыковочный фланец: два концентрических кольца и радиальные рёбра.
 *
 * На чертежах стык всегда двойной линией — одиночный шов читается как
 * деталь, а не как место соединения двух.
 */
private fun flange(
    rInner: Float, rOuter: Float,
    axis: Axis = Axis.Z,
    at: Float = 0f,
    cx: Float = 0f, cy: Float = 0f, cz: Float = 0f,
    segments: Int = 12,
    radial: Int = 8,
): Pair<List<Vertex3D>, List<Edge>> {
    val inner = ringOn(axis, at, rInner, cx, cy, cz, segments)
    val outer = ringOn(axis, at, rOuter, cx, cy, cz, segments)
    val v = inner + outer
    val e = mutableListOf<Edge>()
    e += ringEdges(0, segments)
    e += ringEdges(segments, segments)
    val n = radial.coerceAtLeast(1)
    repeat(n) { i ->
        val idx = (i * segments / n) % segments
        e += Edge(idx, segments + idx)
    }
    return v to e
}

/**
 * Грани плоского кольца-фланца.
 *
 * `flange` имеет **толщину** (`rInner..rOuter`), в отличие от `ring`,
 * у которого одна окружность. Поэтому здесь есть что заливать:
 * каждая грань — квад между внутренней и внешней окружностями.
 *
 * @param segments число сегментов кольца
 */
private fun flangeFaces(segments: Int): List<Face> {
    val n = segments.coerceAtLeast(3)
    val result = mutableListOf<Face>()
    repeat(n) { i ->
        val j = (i + 1) % n
        result += Face(
            vertices = listOf(i, j, n + j, n + i),
            // Фланец лежит в плоскости XY, нормаль — по Z (к камере).
            normal = Vertex3D(0f, 0f, 1f),
        )
    }
    return result
}

/**
 * Рёбра жёсткости вдоль обечайки.
 *
 * Главный слой «инженерности» с референсов: часто посаженные короткие
 * линии. Каждое ребро — отдельная двухвершинная часть, потому что они
 * не связаны между собой, и сшивать их в один каркас незачем.
 */
private fun ribs(
    count: Int,
    radius: Float,
    fromAt: Float, toAt: Float,
    axis: Axis = Axis.Z,
    cx: Float = 0f, cy: Float = 0f, cz: Float = 0f,
    segments: Int = 12,
): Pair<List<Vertex3D>, List<Edge>> {
    val v = mutableListOf<Vertex3D>()
    val e = mutableListOf<Edge>()
    if (count <= 0) return v to e
    // Индексы выбираются СИММЕТРИЧНО относительно оси X.
    //
    // Раньше здесь было `i * segments / count`, и при `count = 3, segments = 12`
    // это давало индексы 0, 4, 8 → точки `x = +0.12, -0.06, -0.06`.
    // Несимметрично: у левого двигателя рёбра смотрели вправо, у правого — влево,
    // и корабль читался как собранный из разных деталей.
    //
    // Теперь углы берутся парами ± вокруг оси X, а при нечётном `count`
    // добавляется точка на самой оси (+90°).
    val ringFrom = ringOn(axis, fromAt, radius, cx, cy, cz, segments)
    val ringTo = ringOn(axis, toAt, radius, cx, cy, cz, segments)
    val indices = symmetricIndices(count, segments)
    indices.forEach { idx ->
        // Кольца считаются один раз на все рёбра, а не внутри цикла:
        // `ringOn` в теле давал бы `count × 2` кольца на вызов.
        val base = v.size
        v += ringFrom[idx]
        v += ringTo[idx]
        e += Edge(base, base + 1)
    }
    return v to e
}

/**
 * Индексы сегментов кольца, симметричные относительно оси X.
 *
 * Для чётного `count` — пары `i` и `segments - i`.
 * Для нечётного — то же плюс точка на оси (`segments / 4` — угол 90°).
 *
 * Симметрия важна для кораблей: без неё левый и правый двигатели
 * выглядят по-разному, хотя строятся одной функцией.
 */
internal fun symmetricIndices(count: Int, segments: Int): List<Int> {
    if (count <= 0 || segments <= 0) return emptyList()
    val result = mutableListOf<Int>()
    // Угол 90° — на оси X (точка `x = 0`). CSS-угол растёт от `+x` против часовой,

    // поэтому `segments / 4` — это верхняя точка кольца.
    val onAxis = (segments / 4) % segments
    if (count % 2 == 1) result += onAxis
    // Пары: равномерно по половине кольца от оси, симметрично (+i и -i).
    val pairs = count / 2
    for (i in 1..pairs) {
        val offset = Math.round(i * (segments / 2).toFloat() / (pairs + 1)).toInt()
        result += (onAxis + offset) % segments
        result += (onAxis - offset + segments * 2) % segments
    }
    return result
}

/**
 * Каркасная сфера: меридианы и параллели.
 *
 * Нужна для реактора и купола дроида. Меридиан — окружность в вертикальной
 * плоскости, параллель — горизонтальное кольцо.
 */
private fun sphere(
    radius: Float,
    cx: Float = 0f, cy: Float = 0f, cz: Float = 0f,
    meridians: Int = 6,
    parallels: Int = 4,
    segments: Int = 12,
): Pair<List<Vertex3D>, List<Edge>> {
    val v = mutableListOf<Vertex3D>()
    val e = mutableListOf<Edge>()

    // Зажимы: при `meridians = 0` деление на ноль даёт NaN, при 1 — вырожденный
    // каркас. Сфера — утилита, её могут позвать с расчётными параметрами.
    val mMeridians = meridians.coerceAtLeast(2)
    val mSegments = segments.coerceAtLeast(3)
    val r0 = radius.coerceAtLeast(0f)

    // Меридианы: окружность в плоскости, повёрнутой вокруг Z.
    repeat(mMeridians) { m ->
        val phi = Math.PI * m / mMeridians
        val base = v.size
        repeat(mSegments) { i ->
            val t = Math.PI * 2 * i / mSegments
            val r = (sin(t) * r0).toFloat()
            v += Vertex3D(
                cx + (r * cos(phi)).toFloat(),
                cy + (r * sin(phi)).toFloat(),
                cz + (cos(t) * r0).toFloat(),
            )
        }
        e += ringEdges(base, mSegments)
    }

    // Параллели: горизонтальные кольца между полюсами.
    for (p in 1..parallels) {
        val t = Math.PI * p / (parallels + 1)
        val ringRadius = (sin(t) * r0).toFloat()
        val z = (cos(t) * r0).toFloat()
        val base = v.size
        v += ringOn(Axis.Z, z, ringRadius, cx, cy, cz, mSegments)
        e += ringEdges(base, mSegments)
    }
    return v to e
}

/**
 * Капсула: цилиндр со скруглёнными торцами.
 *
 * Корпус дроида из обычного цилиндра выглядит обрубленным. Полукольца
 * на торцах дают скругление без кривых — их у нас нет по контракту
 * `Pair<Offset, Offset>`.
 */
private fun capsule(
    radius: Float,
    length: Float,
    axis: Axis = Axis.Z,
    cx: Float = 0f, cy: Float = 0f, cz: Float = 0f,
    segments: Int = 12,
    spokes: Int = 4,
): Pair<List<Vertex3D>, List<Edge>> {
    val body = cylinder(radius, length, axis, cx, cy, cz, segments, spokes)
    val v = body.first.toMutableList()
    val e = body.second.toMutableList()

    // Торцы: полукольцо меньшего радиуса, сдвинутое на четверть радиуса.
    val half = length / 2f
    val capR = radius * 0.55f
    val capOffset = radius * 0.45f

    listOf(-1f, 1f).forEach { sign ->
        val capAt = sign * (half + capOffset * 0.5f)
        val cap = ringOn(axis, capAt, capR, cx, cy, cz, segments)
        val base = v.size
        v += cap
        e += ringEdges(base, segments)
        // Сшивка торца с корпусом — половина образующих, чтобы не сгущать.
        val n = segments.coerceAtLeast(3)
        val sp = spokes.coerceIn(1, n)
        repeat(sp) { i ->
            val idx = (i * n / sp) % n
            val bodyIdx = if (sign < 0) idx else n + idx
            e += Edge(bodyIdx, base + idx)
        }
    }
    return v.toList() to e
}

/**
 * Бронированная плита: параллелепипед со срезанными вертикальными углами.
 *
 * Обычный `box` на крупном слоте выглядит как детский кубик. Срез
 * углов на верхней и нижней грани даёт «броню» без новых вершин
 * в основании — меняются только четыре точки в каждом торце.
 */
private fun plate(
    hx: Float, hy: Float, hz: Float,
    cornerCut: Float = 0.25f,
    cx: Float = 0f, cy: Float = 0f, cz: Float = 0f,
    mirrorX: Boolean = false,
): Pair<List<Vertex3D>, List<Edge>> {
    // Срез задаётся долей меньшей стороны, чтобы на любой плите
    // геометрия оставалась валидной.
    val cut = cornerCut.coerceIn(0f, 0.45f) * minOf(hx, hz)
    // Форма среза АСИММЕТРИЧНА по X: углы задвинуты только со стороны `-x`,
    // а со стороны `+x` — острые. Для симметричной пары (левое/правое крыло)
    // одну половину надо зеркалить, иначе обе смотрят в одну сторону
    // и корабль читается как «два левых крыла».
    //
    // Важно: зеркалится ТОЛЬКО форма (локальные смещения от `cx`), сам `cx`
    // остаётся на месте. Иначе плита зеркалится от нуля и уезжает на чужую сторону.
    val sx = if (mirrorX) -1f else 1f
    fun faceVertices(y: Float): List<Vertex3D> = listOf(
        Vertex3D(cx + sx * (-hx + cut), y, cz - hz),
        Vertex3D(cx + sx * hx, y, cz - hz + cut),
        Vertex3D(cx + sx * hx, y, cz + hz - cut),
        Vertex3D(cx + sx * (-hx + cut), y, cz + hz),
        Vertex3D(cx + sx * -hx, y, cz + hz - cut),
        Vertex3D(cx + sx * -hx, y, cz - hz + cut),
    )

    val bottom = faceVertices(cy - hy)
    val top = faceVertices(cy + hy)
    val n = bottom.size
    val v = bottom + top
    val e = mutableListOf<Edge>()
    e += ringEdges(0, n)
    e += ringEdges(n, n)
    repeat(n) { i -> e += Edge(i, n + i) }
    return v to e
}

/**
 * Грани срезанной плиты — 6-угольная призма.
 *
 * Топология та же, что у плиты: `bottom` (0..n-1), `top` (n..2n-1).
 * Верх и низ — шестиугольники, боковина — `n` квадов.
 *
 * Почему это важно: до этой функции крылья кораблей (они из `plate`)
 * оставались чистым каркасом — заливались только кубы и цилиндры.
 * На референсе крыло — самая крупная плоская часть силуэта,
 * и без заливки модель читалась «решёткой», а не корпусом.
 *
 * Нормали: верх/низ — по `±y`, боковые — радиально в плоскости XZ.
 * `mirrorX` не влияет на нормали: обход вершин уже учитывает зеркало
 * (порядок остаётся верным, меняется только сторона).
 */
internal fun plateFaces(verticesPerRing: Int = 6): List<Face> {
    val n = verticesPerRing.coerceAtLeast(3)
    val result = mutableListOf<Face>()

    // Низ — против часовой, если смотреть снизу.
    result += Face((n - 1 downTo 0).toList(), Vertex3D(0f, -1f, 0f))
    // Верх — обход прямой (вид сверху).
    result += Face((0 until n).toList(), Vertex3D(0f, 1f, 0f))

    // Боковина: квад между i и i+1 на обоих кольцах.
    // Нормаль радиальная — считается по двум точкам вдоль XZ;
    // знак не критичен: culling пропустит невидимые грани по `normal.z`.
    repeat(n) { i ->
        val j = (i + 1) % n
        val angle = 2.0 * Math.PI * (i + 0.5) / n
        // Боковые стороны шестиугольника ориентированы по нормалям рёбер.
        // Для призмы достаточно горизонтальной нормали наружу.
        val nx = Math.cos(angle).toFloat()
        val nz = Math.sin(angle).toFloat()
        result += Face(listOf(i, j, n + j, n + i), Vertex3D(nx, 0f, nz))
    }
    return result
}

private fun sphereFaces(
    meridians: Int,
    parallels: Int,
    segments: Int,
): List<Face> {
    val m = meridians.coerceAtLeast(2)
    val p = parallels.coerceAtLeast(1)
    val n = segments.coerceAtLeast(3)
    val result = mutableListOf<Face>()

    // Меридианы — это полукруги. Квады строятся между соседними
    // полукругами: всего `m` полос по `n` сегментов.
    repeat(m - 1) { mi ->
        val a = mi * n
        val b = (mi + 1) * n
        repeat(n) { i ->
            val j = (i + 1) % n
            // Нормаль — наружу от центра сферы, по середине грани.
            val phi = Math.PI * (mi + 0.5) / m
            val t = Math.PI * 2 * (i + 0.5) / n
            result += Face(
                vertices = listOf(a + i, a + j, b + j, b + i),
                normal = Vertex3D(
                    (sin(phi) * cos(t)).toFloat(),
                    (sin(phi) * sin(t)).toFloat(),
                    cos(phi).toFloat(),
                ),
            )
        }
    }

    // Параллели идут после меридианов, полосами той же ширины.
    val parallelBase = m * n
    repeat(p) { pi ->
        val a = parallelBase + pi * n
        val b = if (pi + 1 < p) a + n else parallelBase
        repeat(n) { i ->
            val j = (i + 1) % n
            val phi = Math.PI * (pi + 1) / (p + 1)
            val t = Math.PI * 2 * (i + 0.5) / n
            result += Face(
                vertices = listOf(a + i, a + j, b + j, b + i),
                normal = Vertex3D(
                    (sin(phi) * cos(t)).toFloat(),
                    (sin(phi) * sin(t)).toFloat(),
                    cos(phi).toFloat(),
                ),
            )
        }
    }

    return result
}

/**
 * ACTIVITY Фаза 6: грани куба по уже построенным вершинам.
 *
 * Вершины `box()` идут двумя четвёрками — задняя и передняя грань, —
 * поэтому грани получаются без вывода циклов по рёбрам.
 *
 * Порядок обхода **важен**: нормаль считается по правилу правой руки,
 * и перепутанный обход вывернет грань наизнанку (culling тогда
 * отсечёт лицевые грани и оставит изнанку).
 */
private fun boxFaces(): List<Face> = listOf(
    // Задняя грань (вершины 0..3) смотрит в -z.
    Face(listOf(0, 1, 2, 3), Vertex3D(0f, 0f, -1f)),
    // Передняя грань (4..7) смотрит в +z.
    Face(listOf(4, 7, 6, 5), Vertex3D(0f, 0f, 1f)),
    // Боковые: верх, низ, левая, правая.
    Face(listOf(0, 4, 5, 1), Vertex3D(0f, 1f, 0f)),
    Face(listOf(2, 6, 7, 3), Vertex3D(0f, -1f, 0f)),
    Face(listOf(0, 3, 7, 4), Vertex3D(-1f, 0f, 0f)),
    Face(listOf(1, 5, 6, 2), Vertex3D(1f, 0f, 0f)),
)

/**
 * Модель по типу слота и тиру.
 *
 * Тир меняет **геометрию**, а не цвет: Mk1 — одна ствол, Mk2 — два, Mk3 —
 * три плюс радиаторные рёбра. Игрок видит разницу в силе прямо в сетке,
 * не открывая тултип.
 */
internal fun wireModel(type: SlotType, tier: Int = 1, detail: Int = 12): WireModel {
    val t = tier.coerceIn(1, 3)
    // 3D-ROADMAP 2.2: детализация по размеру иконки.
    //
    // На 48dp двенадцать сегментов дают кашу: линии сливаются.
    // Масштабируем число сегментов, зажав его в 6..16.
    // 3D-ROADMAP 2.2: адаптивные сегменты.
    //
    // На 48dp двенадцать сегментов дают кашу: линии сливаются.
    // На 96dp и больше — наоборот, видно угловатость. Поднимаем
    // потолок до 24: на крупных показах (песочница, экран корабля)
    // цилиндры и сферы становятся заметно глаже, и граней вдвое больше.
    // Нижняя граница 6 осталась: на иконке модуля больше не нужно.
    val k = (detail.toFloat() / 12f).coerceIn(0.5f, 2.0f)
    fun det(base: Int): Int = (base * k).toInt().coerceIn(6, 24)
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

        // Двигатель: круглый корпус, фланцы на стыках, раструб сопла.
        //
        // Чертёжность даёт не сам корпус, а стыки: фланец — двойная
        // линия там, где две детали соединяются.
        SlotType.ENGINE -> buildList {
            // Корпус и передний стык
            add(cylinder(0.42f, 0.62f, Axis.Z, cz = 0.18f, segments = det(12)))
            add(flange(0.42f, 0.52f, Axis.Z, at = 0.50f))

            when (t) {
                1 -> {
                    add(cone(0.34f, 0.52f, 0.40f, Axis.Z, cz = -0.34f, segments = det(12)))
                    add(ribs(4, 0.48f, -0.44f, -0.30f))
                }
                2 -> {
                    // Два сопла симметрично по X
                    add(cone(0.24f, 0.36f, 0.34f, Axis.Z, cx = -0.26f, cz = -0.34f, segments = det(10)))
                    add(cone(0.24f, 0.36f, 0.34f, Axis.Z, cx = 0.26f, cz = -0.34f, segments = det(10)))
                    add(ribs(4, 0.34f, -0.42f, -0.30f, cx = -0.26f))
                    add(ribs(4, 0.34f, -0.42f, -0.30f, cx = 0.26f))
                }
                else -> {
                    // Большое сопло + внешняя обечайка на фланцах
                    add(cone(0.40f, 0.66f, 0.46f, Axis.Z, cz = -0.38f, segments = det(14)))
                    add(flange(0.42f, 0.58f, Axis.Z, at = -0.14f))
                    add(flange(0.60f, 0.70f, Axis.Z, at = -0.58f))
                    add(ribs(6, 0.56f, -0.58f, -0.20f))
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

        // Корпус: обтекаемый силуэт, а не куб.
        //
        // На референсе корабль сверху — это сужение от носа к корме и
        // поперечные шпангоуты. Два блока разного сечения дают силуэт,
        // шпангоуты — «инженерность».
        SlotType.HULL -> buildList {
            // 3D-ROADMAP 2.4: обтекаемый силуэт.
            //
            // Два куба читались как два кирпича, а не как корпус.
            // Нос — усечённый конус (сужение вперёд), корпус —
            // прямоугольный мидель, корма — расширение.
            add(cone(0.30f, 0.10f, 0.62f, Axis.X, cx = -0.55f, segments = det(10)))
            add(box(0.56f, 0.22f, 0.34f, cx = -0.02f))
            // Корма шире миделя — силуэт читается как судно.
            add(plate(0.30f, 0.13f, 0.20f, cornerCut = 0.35f, cx = 0.44f))
            // Палуба: продольная линия по центру
            add(
                listOf(Vertex3D(-0.86f, 0.24f, 0f), Vertex3D(0.74f, 0.24f, 0f)) to
                    listOf(Edge(0, 1)),
            )
            // Шпангоуты — поперечные рёбра на палубе
            add(ribs(3, 0.26f, 0.24f, 0.26f, Axis.X, cx = -0.20f))
            add(ribs(2, 0.30f, 0.24f, 0.30f, Axis.X, cx = 0.36f))

            if (t >= 2) {
                // Бронеплиты по бортам
                add(plate(0.12f, 0.22f, 0.34f, cornerCut = 0.3f, cx = -0.88f))
                add(plate(0.12f, 0.22f, 0.34f, cornerCut = 0.3f, cx = 0.88f))
            }
            if (t >= 3) {
                // Башня: цилиндр + фланец основания
                add(cylinder(0.22f, 0.30f, Axis.Z, cz = 0.46f, segments = det(10)))
                add(flange(0.22f, 0.32f, Axis.Z, at = 0.32f, segments = det(10)))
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
            add(ring(if (t == 1) 0.30f else 0.38f, cz = top, segments = det(12)))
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
            add(ring(0.18f, cz = 0.92f, segments = det(10)))
            if (t >= 2) add(ring(0.30f, cz = 0.60f, segments = det(12)))
            if (t >= 3) add(ring(0.42f, cz = 0.20f, segments = det(14)))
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

        // Дроид: купол-сфера, корпус-капсула, манипуляторы, антиграв.
        //
        // Раньше здесь был куб с кольцом — то есть заглушка. На референсе
        // робот читается головой и руками; их и строим.
        SlotType.SPECIAL, SlotType.UTILITY -> buildList {
            // Корпус
            add(capsule(0.34f, 0.44f, Axis.Z, cz = -0.10f, segments = det(12)))
            // Купол
            add(sphere(0.26f, cz = 0.38f, meridians = 6, parallels = 3, segments = det(10)))
            // Стык купола с корпусом
            add(flange(0.26f, 0.36f, Axis.Z, at = 0.14f, segments = det(12)))
            // Антиграв-опора
            add(ring(0.34f, cz = -0.44f, segments = det(12)))
            add(cylinder(0.18f, 0.10f, Axis.Z, cz = -0.40f, segments = det(10)))

            // Руки-манипуляторы: плечо + предплечье со сдвигом
            add(box(0.20f, 0.06f, 0.06f, cx = -0.46f, cy = 0.02f))
            add(box(0.06f, 0.18f, 0.06f, cx = -0.62f, cy = -0.12f))
            add(box(0.20f, 0.06f, 0.06f, cx = 0.46f, cy = 0.02f))
            add(box(0.06f, 0.18f, 0.06f, cx = 0.62f, cy = -0.12f))

            if (t >= 2) {
                // Второе кольцо антиграва и антенна
                add(ring(0.40f, cz = -0.50f, segments = det(12)))
                add(
                    listOf(Vertex3D(0.10f, 0.62f, 0f), Vertex3D(0.20f, 0.88f, 0f)) to
                        listOf(Edge(0, 1)),
                )
            }
            if (t >= 3) {
                // Третий манипулятор снизу + сенсор в куполе
                add(box(0.06f, 0.22f, 0.06f, cy = -0.54f))
                add(sphere(0.10f, cz = 0.38f, meridians = 4, parallels = 2, segments = det(8)))
            }
        }
    }

    // Склеиваем части со сдвигом индексов.
    //
    // ACTIVITY Фаза 6: грани есть только у кубов. Части — это пары
    // (вершины, рёбра), у них нет своей информации о гранях, поэтому
    // грани добавляются отдельно для цельных кубических моделей.
    val vertices = mutableListOf<Vertex3D>()
    val edges = mutableListOf<Edge>()
    parts.forEach { (vs, es) ->
        val base = vertices.size
        vertices += vs
        es.forEach { e -> edges += Edge(base + e.start, base + e.end) }
    }

    // Грани строятся по ИНДЕКСАМ КУБИЧЕСКИХ ЧАСТЕЙ со сдвигом `base`.
    //
    // Признак «8 вершин» не годится: `plate()` тоже даёт восемь вершин,
    // но его грани — шестиугольники, а не четырёхугольники. Поэтому
    // список кубических частей задаётся явно по типу модели.
    //
    // Сдвиг считается тем же проходом, что и для рёбер — один `base` на часть.
    val boxPartIndexes: List<Int> = when (type) {
        // Корпус — первый куб, остальное стволы и приклад.
        SlotType.WEAPON -> listOf(0)
        // Бак — первый куб, дальше обручи; выше тира есть второй куб в конце.
        SlotType.FUEL -> if (t >= 3) listOf(0, 4) else listOf(0)
        // Карго — все части кубы, их число зависит от тира.
        SlotType.CARGO -> when (t) {
            1 -> listOf(0, 1)
            2 -> listOf(0, 1, 2)
            else -> listOf(0, 1, 2, 3)
        }
        // Реактор — первый куб, дальше кольца.
        SlotType.REACTOR -> listOf(0)
        // Локатор — первый куб, дальше антенна и кольца.
        SlotType.LOCATOR -> listOf(0)
        // Корпус: мидель — куб (часть 1); нос — конус, корма — плита.
        SlotType.HULL -> listOf(1)
        else -> emptyList()
    }

    // Грани тел вращения: индекс части → число сегментов.
    //
    // Сегменты известны только внутри вызова `cylinder()`/`cone()`,
    // поэтому они дублируются здесь. Число должно совпадать
    // с тем, что передано в примитив, иначе индексы граней разъедутся
    // с вершинами — молча, без исключения. Проверяется тестом.
    val ringSegments: Map<Int, Int> = when (type) {
        // Корпус двигателя + раструбы сопел.
        SlotType.ENGINE -> when (t) {
            1 -> mapOf(0 to det(12), 2 to det(12))
            2 -> mapOf(0 to det(12), 2 to det(10), 3 to det(10))
            else -> mapOf(0 to det(12), 2 to det(10), 3 to det(10), 4 to det(14))
        }
        // Капсула целиком в части 0 — для неё отдельная схема ниже.
        SlotType.SPECIAL, SlotType.UTILITY -> emptyMap()
        // Нос корпуса — усечённый конус.
        SlotType.HULL -> mapOf(0 to det(10))
        else -> emptyMap()
    }

    // Сферы: индекс части → (меридианы, параллели, сегменты).
    //
    // Порядок частей дроида: 0 капсула, 1 купол, 2 фланец, 3 кольцо,
    // 4 цилиндр, 5-8 кубы-руки; выше тира — кольцо, антенна, куб,
    // сенсор. Числа должны совпадать с вызовами `sphere()` — иначе
    // индексы граней разъедутся молча.
    val sphereParts: Map<Int, Triple<Int, Int, Int>> = when (type) {
        SlotType.SPECIAL, SlotType.UTILITY -> buildMap {
            put(1, Triple(6, 3, det(10)))
            if (t >= 3) put(11, Triple(4, 2, det(8)))
        }
        else -> emptyMap()
    }

    // Капсулы: индекс части → число сегментов.
    val capsuleParts: Map<Int, Int> = when (type) {
        SlotType.SPECIAL, SlotType.UTILITY -> mapOf(0 to det(12))
        else -> emptyMap()
    }

    // Фланцы: индекс части → число сегментов.
    //
    // `flange` — единственный «плоский» примитив с толщиной
    // (`rInner..rOuter`), поэтому его есть чем залить, в отличие
    // от `ring` с одной окружностью.
    //
    // 12 у `ENGINE` — не `det(12)`: там `flange` вызывается
    // с дефолтным `segments`, и расхождение сломало бы индексы.
    val flangeParts: Map<Int, Int> = when (type) {
        SlotType.ENGINE -> mapOf(1 to 12)
        else -> emptyMap()
    }

    val faces = mutableListOf<Face>()
    run {
        var base = 0
        parts.forEachIndexed { index, part ->
            if (index in boxPartIndexes) {
                boxFaces().forEach { f ->
                    faces += Face(f.vertices.map { base + it }, f.normal)
                }
            }
            // ACTIVITY Фаза 6 / 3D-ROADMAP 2.1: грани тел вращения.
            //
            // Цилиндр и конус строятся как два кольца по `segments`
            // вершин, поэтому их грани выводятся по индексам внутри
            // части — тот же `base`, что и у рёбер.
            val seg = ringSegments[index] ?: 0
            if (seg > 0) {
                ringFaces(seg).forEach { f ->
                    faces += Face(f.vertices.map { base + it }, f.normal)
                }
            }
            // Сфера: грани по меридианам и параллелям.
            val sph = sphereParts[index]
            if (sph != null) {
                sphereFaces(sph.first, sph.second, sph.third).forEach { f ->
                    faces += Face(f.vertices.map { base + it }, f.normal)
                }
            }
            // Капсула.
            val capSeg = capsuleParts[index]
            if (capSeg != null) {
                capsuleFaces(capSeg).forEach { f ->
                    faces += Face(f.vertices.map { base + it }, f.normal)
                }
            }
            // Фланец — кольцо с толщиной.
            val flSeg = flangeParts[index]
            if (flSeg != null) {
                flangeFaces(flSeg).forEach { f ->
                    faces += Face(f.vertices.map { base + it }, f.normal)
                }
            }
            base += part.first.size
        }
    }
    return WireModel(vertices, edges, faces)
}

/**
 * ACTIVITY Фаза 6: грани капсулы.
 *
 * `capsule()` = `cylinder()` (два кольца по `segments`) плюс два
 * торцевых кольца того же размера. Значит индексы известны точно:
 * `0..n-1` заднее, `n..2n-1` переднее, `2n..3n-1` и `3n..4n-1` — торцы.
 *
 * Боковые грани строятся как у цилиндра, торцевые — как квады между
 * кольцом тела и торцевым кольцом.
 */
private fun capsuleFaces(segments: Int): List<Face> {
    val n = segments.coerceAtLeast(3)
    val result = ringFaces(n).toMutableList()

    // Торцевые полосы: от торца тела к внешнему кольцу.
    // Задняя — между кольцом 0 и кольцом 2n, передняя — между n и 3n.
    listOf(0 to 2 * n, n to 3 * n).forEach { (bodyBase, capBase) ->
        repeat(n) { i ->
            val j = (i + 1) % n
            val angle = 2.0 * PI * (i + 0.5) / n
            result += Face(
                vertices = listOf(
                    bodyBase + i, bodyBase + j, capBase + j, capBase + i,
                ),
                normal = Vertex3D(cos(angle).toFloat(), sin(angle).toFloat(), 0f),
            )
        }
    }

    // Внешние торцы капсулы — два многоугольника.
    result += Face((2 * n until 3 * n).toList(), Vertex3D(0f, 0f, -1f))
    result += Face((3 * n until 4 * n).toList(), Vertex3D(0f, 0f, 1f))

    return result
}

/**
 * Грани тела вращения из двух колец по [segments] вершин.
 *
 * ## Порядок вершин колец
 *
 * `cylinder()` и `cone()` кладут сначала заднее кольцо (индексы
 * `0 until n`), затем переднее (`n until 2n`), а ось смотрит в `+z`.
 * Значит боковые грани — это `(i, i+1, n+i+1, n+i)`.
 *
 * ## Нормали
 *
 * Считаются по центру грани относительно оси: у боковой грани нормаль
 * радиальная, у торца — осевая. Нормаль нужна для culling и flat shading,
 * поэтому она не может быть нулевой.
 *
 * ## Торцы
 *
 * Крышки описываются как один многоугольник из `n` вершин:
 * `drawPath` рисует любой замкнутый контур, и дробить на треугольники
 * незачем.
 */
private fun ringFaces(segments: Int): List<Face> {
    val n = segments.coerceAtLeast(3)
    val result = mutableListOf<Face>()

    // Боковые грани: квад между соответствующими вершинами колец.
    repeat(n) { i ->
        val j = (i + 1) % n
        val angle = 2.0 * PI * (i + 0.5) / n
        result += Face(
            vertices = listOf(i, j, n + j, n + i),
            // Радиальная нормаль наружу: cos по X, sin по Y.
            normal = Vertex3D(cos(angle).toFloat(), sin(angle).toFloat(), 0f),
        )
    }

    // Торцы: задний смотрит в −z, передний в +z.
    val backRing = (0 until n).toList()
    val frontRing = (n until 2 * n).toList()
    result += Face(backRing, Vertex3D(0f, 0f, -1f))
    result += Face(frontRing, Vertex3D(0f, 0f, 1f))

    return result
}

// ─── Корабли из примитивов ────────────────────────────────────────────────

/**
 * Число сегментов у круглых частей по размеру иконки.
 *
 * На 48dp двенадцать сегментов дают кашу из линий; на 96dp восемь
 * читаются как многоугольник. Одна точка правды и для игры,
 * и для стенда.
 */
internal fun detailForIconSize(sizeDp: Float): Int = when {
    sizeDp < 56f -> 8
    sizeDp < 80f -> 10
    // С 96dp видны отдельные сегменты — даём больше геометрии.
    // 20 вместо 14: при `k = 20/12 = 1.67` цилиндр получает 20 сегментов,
    // сфера — больше граней на заливку, и «решётка» читается корпусом.
    else -> 20
}

/**
 * Склеивает части корабля в одну модель со сдвигом индексов рёбер.
 *
 * Нужен именно для кораблей: они собираются из десятка примитивов
 * (в отличие от модуля, где частей два-три), и складывать рёбра руками
 * с пересчётом смещений — гарантированная ошибка.
 */
/**
 * Часть корабля: вершины, рёбра **и грани**.
 *
 * `wireModel` собирает грани отдельно, зная карту «индекс части →
 * число сегментов». Для корабля такая карта была бы списком на десяток
 * индексов — и любая правка модели её ломала бы. Поэтому часть несёт
 * грани сразу, а `mergeShip` только сдвигает индексы.
 */
private data class ShipPart(
    val vertices: List<Vertex3D>,
    val edges: List<Edge>,
    val faces: List<Face> = emptyList(),
)

private fun boxPart(
    hx: Float, hy: Float, hz: Float,
    cx: Float = 0f, cy: Float = 0f, cz: Float = 0f,
): ShipPart {
    val (v, e) = box(hx, hy, hz, cx, cy, cz)
    return ShipPart(v, e, boxFaces())
}

private fun platePart(
    hx: Float, hy: Float, hz: Float,
    cornerCut: Float = 0.25f,
    cx: Float = 0f, cy: Float = 0f, cz: Float = 0f,
    mirrorX: Boolean = false,
): ShipPart {
    val (v, e) = plate(hx, hy, hz, cornerCut, cx, cy, cz, mirrorX)
    // Крылья и лопатки — самая крупная плоская часть силуэта,
    // и без заливки они читаются решёткой, а не корпусом.
    return ShipPart(v, e, plateFaces())
}

private fun cylinderPart(
    radius: Float, length: Float,
    axis: Axis = Axis.Z,
    cx: Float = 0f, cy: Float = 0f, cz: Float = 0f,
    segments: Int = 12,
): ShipPart {
    val (v, e) = cylinder(radius, length, axis, cx, cy, cz, segments)
    return ShipPart(v, e, ringFaces(segments))
}

private fun conePart(
    r0: Float, r1: Float, length: Float,
    axis: Axis = Axis.Z,
    cx: Float = 0f, cy: Float = 0f, cz: Float = 0f,
    segments: Int = 12,
): ShipPart {
    val (v, e) = cone(r0, r1, length, axis, cx, cy, cz, segments)
    return ShipPart(v, e, ringFaces(segments))
}

private fun spherePart(
    radius: Float,
    cx: Float = 0f, cy: Float = 0f, cz: Float = 0f,
    meridians: Int = 6, parallels: Int = 4, segments: Int = 12,
): ShipPart {
    val (v, e) = sphere(radius, cx, cy, cz, meridians, parallels, segments)
    return ShipPart(v, e, sphereFaces(meridians, parallels, segments))
}

private fun capsulePart(
    radius: Float, length: Float,
    axis: Axis = Axis.Z,
    cx: Float = 0f, cy: Float = 0f, cz: Float = 0f,
    segments: Int = 12,
): ShipPart {
    val (v, e) = capsule(radius, length, axis, cx, cy, cz, segments)
    return ShipPart(v, e, capsuleFaces(segments))
}

/** Кольцо — без граней: у него нет толщины, заливать нечего. */
private fun ringPart(radius: Float, cz: Float, segments: Int = 16): ShipPart {
    val (v, e) = ring(radius, cz, segments)
    return ShipPart(v, e)
}

private fun ribsPart(
    count: Int, radius: Float, fromAt: Float, toAt: Float,
    axis: Axis = Axis.Z,
    cx: Float = 0f, cy: Float = 0f, cz: Float = 0f,
    segments: Int = 12,
): ShipPart {
    val (v, e) = ribs(count, radius, fromAt, toAt, axis, cx, cy, cz, segments)
    return ShipPart(v, e)
}

/**
 * Склеивает части корабля в одну модель со сдвигом индексов рёбер и граней.
 *
 * Нужен именно для кораблей: они собираются из десятка примитивов
 * (в отличие от модуля, где частей два-три), и складывать рёбра руками
 * с пересчётом смещений — гарантированная ошибка.
 */
private fun mergeShip(parts: List<ShipPart>): WireModel {
    val vertices = mutableListOf<Vertex3D>()
    val edges = mutableListOf<Edge>()
    val faces = mutableListOf<Face>()
    parts.forEach { part ->
        val offset = vertices.size
        vertices += part.vertices
        part.edges.forEach { edges += Edge(it.start + offset, it.end + offset) }
        // Грани сдвигаются тем же `offset`: без этого заливка легла бы
        // на вершины соседних частей и молча рисовала бы мусор.
        part.faces.forEach { f ->
            faces += Face(f.vertices.map { it + offset }, f.normal)
        }
    }
    return WireModel(vertices = vertices, edges = edges, faces = faces)
}

/**
 * Лёгкий истребитель — «хищная птица».
 *
 * Читается по силуэту: обтекаемый нос, стреловидные крылья назад,
 * пушки вперёд. Текстуры и блики `Wire3D` не умеет — и не должен:
 * на 96dp узнаётся контур, а не заклёпки.
 *
 * @param detail число сегментов у круглых частей (адаптивное из
 *   `HologramIcon`: на мелком гексе 12 сегментов дают кашу)
 */
internal fun interceptorModel(detail: Int = 12): WireModel {
    val parts = buildList {
        // Корпус-капсула: скруглённый нос бесплатно, без отдельной сферы.
        add(capsulePart(radius = 0.15f, length = 0.62f, axis = Axis.Z, segments = detail))

        // Кабина — сфера сверху, меньше корпуса: на 96dp читается фонарём.
        add(spherePart(radius = 0.11f, cy = 0.16f, meridians = 4, parallels = 2, segments = detail))

        // Крылья: стреловидные назад, а не в стороны.
        //
        // Было наоборот: плита широкая по X и короткая по Z — читалась
        // как лопата сбоку корпуса. Теперь узкая по X, длинная по Z,
        // сдвинута назад — как крыло самолёта.
        add(platePart(hx = 0.17f, hy = 0.022f, hz = 0.42f, cornerCut = 0.35f, cx = -0.34f, cy = -0.02f, cz = -0.22f))
        add(platePart(hx = 0.17f, hy = 0.022f, hz = 0.42f, cornerCut = 0.35f, cx = 0.34f, cy = -0.02f, cz = -0.22f, mirrorX = true))

        // Двигатели в корне крыльев + раструбы сопел.
        add(cylinderPart(radius = 0.09f, length = 0.34f, axis = Axis.Z, cx = -0.3f, cz = -0.42f, segments = detail))
        add(cylinderPart(radius = 0.09f, length = 0.34f, axis = Axis.Z, cx = 0.3f, cz = -0.42f, segments = detail))
        add(conePart(r0 = 0.09f, r1 = 0.045f, length = 0.14f, axis = Axis.Z, cx = -0.3f, cz = -0.62f, segments = detail))
        add(conePart(r0 = 0.09f, r1 = 0.045f, length = 0.14f, axis = Axis.Z, cx = 0.3f, cz = -0.62f, segments = detail))

        // Пушки на концах крыльев — торчат вперёд, читаются как оружие.
        add(boxPart(hx = 0.02f, hy = 0.02f, hz = 0.30f, cx = -0.46f, cz = 0.05f))
        add(boxPart(hx = 0.02f, hy = 0.02f, hz = 0.30f, cx = 0.46f, cz = 0.05f))
    }
    return mergeShip(parts)
}

/**
 * Тяжёлый бомбардировщик — «ступенчатая броня».
 *
 * Три наложенных короба дают уступы на силуэте, четыре двигателя
 * с рёбрами — ощущение массы сзади, усечённый конус — тяжёлый нос.
 */
internal fun bomberModel(detail: Int = 12): WireModel {
    val parts = buildList {
        // Ступенчатый корпус: три короба разной ширины.
        add(boxPart(hx = 0.25f, hy = 0.12f, hz = 0.45f, cz = -0.05f))
        add(boxPart(hx = 0.31f, hy = 0.1f, hz = 0.3f, cz = -0.22f))
        add(boxPart(hx = 0.19f, hy = 0.15f, hz = 0.25f, cz = 0.2f))

        // Нос — усечённый конус.
        add(conePart(r0 = 0.2f, r1 = 0.09f, length = 0.3f, axis = Axis.Z, cz = 0.48f, segments = detail))

        // Массивные крылья: длинные вдоль корпуса, а не «полки в стороны».
        //
        // Было hx = 0.46 при cx = ±0.66 — тяжёлая плита, висящая сбоку.
        // Для бомбардировщика нужна плоскость вдоль фюзеляжа.
        add(platePart(hx = 0.22f, hy = 0.04f, hz = 0.52f, cornerCut = 0.3f, cx = -0.42f, cy = -0.04f, cz = -0.16f))
        add(platePart(hx = 0.22f, hy = 0.04f, hz = 0.52f, cornerCut = 0.3f, cx = 0.42f, cy = -0.04f, cz = -0.16f, mirrorX = true))

        // Четыре двигателя с рёбрами жёсткости.
        listOf(-0.45f, -0.15f, 0.15f, 0.45f).forEach { x ->
            add(cylinderPart(radius = 0.11f, length = 0.5f, axis = Axis.Z, cx = x, cz = -0.48f, segments = detail))
            add(ribsPart(count = 3, radius = 0.12f, fromAt = -0.25f, toAt = 0.25f, axis = Axis.Z, cx = x, cz = -0.48f, segments = detail))
        }

        // Надстройки — башни на палубе.
        add(boxPart(hx = 0.07f, hy = 0.06f, hz = 0.07f, cy = 0.2f, cz = 0.26f))
        add(boxPart(hx = 0.07f, hy = 0.06f, hz = 0.07f, cy = 0.2f, cz = -0.3f))
    }
    return mergeShip(parts)
}

// ─── Корабль из слотов: загрузка + отрыв ─────────────────────────────

/** Модуль, надетый на конкретный слот корпуса. */
internal data class MountedModule(
    val slotType: SlotType,
    /** 0..1 — доля прочности; `0` — модуль оторвало. */
    val durabilityRatio: Float,
)

/**
 * Позиция модуля на корпусе в долях габарита: `x` влево-вправо,
 * `y` вверх-вниз, `z` вперёд-назад.
 *
 * Вынесено отдельно от `Slot`, чтобы сборку можно было тестировать
 * без домена: здесь только геометрия.
 */
internal data class SlotAnchor(val x: Float, val y: Float, val z: Float)

/**
 * Раскладка слотов на корпусе.
 *
 * Гнездо `(row, col)` в сетке слотов переводится в точку 3D простым
 * правилом: ряд — это крыло, колонка — продольная позиция.
 *
 * ## Почему без таблицы на каждый корпус
 *
 * Ручная таблица координат для пяти корпусов × до десяти слотов —
 * это 50 чисел, которые никто не проверит глазами. А правило даёт
 * читаемую раскладку сразу и не требует правки при добавлении корпуса.
 */
internal fun anchorForSlot(row: Int, col: Int, cols: Int): SlotAnchor {
    // `row` 0 — центр, 1 — верх/право, -1 — низ/лево.
    val lateral = row * 0.34f
    // Колонки идут от носа (z+) к корме (z-).
    val span = 0.9f
    val t = if (cols <= 1) 0.5f else col.toFloat() / (cols - 1).toFloat()
    val longitudinal = span * (0.5f - t)
    return SlotAnchor(x = lateral, y = 0.12f, z = longitudinal)
}

/**
 * Собирает корабль из слотов: корпус + то, что надето.
 *
 * ## Пропавшие модули — бесплатно
 *
 * Сломанный (`durabilityRatio == 0`) или пустой слот просто **не добавляет
 * геометрию**. Это и есть «отрыв»: линий становится меньше, кадр легче.
 * Отдельного «эффекта отрыва» здесь нет — он был бы только визуальной
 * заменой того же самого.
 *
 * @param hull модель корпуса (обычно `wireModel(SlotType.HULL, tier)`)
 * @param modules надетые модули; пустые и сломанные отфильтруются внутри
 */
internal fun shipWithModules(
    hull: WireModel,
    modules: List<MountedModule>,
    detail: Int = 12,
): WireModel {
    val parts = mutableListOf<ShipPart>()
    parts += ShipPart(hull.vertices, hull.edges, hull.faces)

    var mounted = 0
    modules.forEach { module ->
        // Оторванный или пустой модуль геометрии не даёт.
        if (module.durabilityRatio <= 0f) return@forEach
        if (module.slotType == SlotType.HULL) return@forEach

        val anchor = anchorForSlot(row = 0, col = mounted, cols = 5)
        val piece = moduleModel(module.slotType, detail)
        val shifted = piece.vertices.map { v ->
            Vertex3D(v.x * 0.55f + anchor.x, v.y * 0.55f + anchor.y, v.z * 0.55f + anchor.z)
        }
        parts += ShipPart(shifted, piece.edges, piece.faces)
        mounted += 1
    }
    return mergeShip(parts)
}

/** Модель надетого модуля — компактная, чтобы читалась на корпусе. */
private fun moduleModel(type: SlotType, detail: Int): ShipPart = when (type) {
    SlotType.WEAPON -> boxPart(hx = 0.08f, hy = 0.05f, hz = 0.22f)
    SlotType.ENGINE -> cylinderPart(radius = 0.08f, length = 0.16f, axis = Axis.Z, segments = detail)
    SlotType.REACTOR -> boxPart(hx = 0.09f, hy = 0.09f, hz = 0.09f)
    SlotType.SHIELD -> ringPart(radius = 0.14f, cz = 0f, segments = detail)
    SlotType.FUEL -> boxPart(hx = 0.08f, hy = 0.08f, hz = 0.14f)
    SlotType.CARGO -> boxPart(hx = 0.1f, hy = 0.06f, hz = 0.1f)
    SlotType.SCANNER -> ringPart(radius = 0.1f, cz = 0f, segments = detail)
    SlotType.LOCATOR -> boxPart(hx = 0.05f, hy = 0.05f, hz = 0.12f)
    SlotType.SPECIAL -> spherePart(radius = 0.08f, segments = detail)
    SlotType.UTILITY -> boxPart(hx = 0.07f, hy = 0.07f, hz = 0.07f)
    SlotType.HULL -> boxPart(hx = 0.1f, hy = 0.1f, hz = 0.1f)
    SlotType.SHIELD_SPECIAL -> ringPart(radius = 0.12f, cz = 0f, segments = detail)
}
