package org.oncraft.ui.desktop.sandbox

import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.ui.desktop.theme.Edge
import org.oncraft.ui.desktop.theme.Vertex3D
import org.oncraft.ui.desktop.theme.WireModel

/**
 * Чистая логика редактора каркасов — без Compose.
 *
 * ## Зачем отдельно от окна
 *
 * Вся математика проекций и валидация рёбер должны быть проверяемы тестом.
 * Если положить их внутрь `@Composable`, тест потребует UI-раннер, и
 * ошибка в проекции проявится только глазами. Здесь же — обычные функции,
 * которые дергает и окно, и тест.
 *
 * ## Система координат
 *
 * Модельные оси в `Wire3D`: `x` — вперёд (нос), `y` — вверх, `z` — вбок.
 * На экране Y растёт **вниз**, поэтому при обратной проекции знак `y`
 * инвертируется. Это единственное место, где знак имеет значение: если
 * его забыть, точки будут ставиться зеркально по вертикали.
 */

/** Какой вид ортопроекции. */
enum class OrthoView {
    /** Вид спереди: смотрим вдоль −Z. Экран X ← модельный X, экран Y ← модельный Y. */
    FRONT,

    /** Вид сбоку: смотрим вдоль +X. Экран X ← модельный Z, экран Y ← модельный Y. */
    SIDE,

    /** Вид сверху: смотрим вдоль −Y. Экран X ← модельный X, экран Y ← модельный Z. */
    TOP,
}

/**
 * Масштаб и центр вида: сколько пикселей на одну модельную единицу.
 *
 * `pixelsPerUnit` одинаков для всех трёх видов намеренно: иначе точка,
 * поставленная в Front на высоте 0.5, в Side оказалась бы на другой высоте,
 * и «три проекции» перестали бы быть проекциями одного объекта.
 */
data class ViewMetrics(
    val width: Float,
    val height: Float,
    val pixelsPerUnit: Float,
) {
    val centerX: Float get() = width / 2f
    val centerY: Float get() = height / 2f
}

/** Экранная точка → модельные координаты для конкретного вида. */
data class EditPoint(val modelX: Float, val modelY: Float, val modelZ: Float)

/**
 * Обратная проекция: пиксель на экране вида → две модельные оси.
 *
 * Третья ось берётся из [carried] — значения, «взятого» из предыдущей
 * операции. Иначе клик в Front не знает, на какой глубине ставить точку.
 */
fun screenToModel(
    view: OrthoView,
    metrics: ViewMetrics,
    screenX: Float,
    screenY: Float,
    carried: EditPoint,
): EditPoint {
    val dx = (screenX - metrics.centerX) / metrics.pixelsPerUnit
    // Экранный Y растёт вниз, модельный — вверх.
    val dy = (metrics.centerY - screenY) / metrics.pixelsPerUnit
    return when (view) {
        OrthoView.FRONT -> EditPoint(modelX = dx, modelY = dy, modelZ = carried.modelZ)
        OrthoView.SIDE -> EditPoint(modelX = carried.modelX, modelY = dy, modelZ = dx)
        OrthoView.TOP -> EditPoint(modelX = dx, modelY = carried.modelY, modelZ = dy)
    }
}

/** Прямая проекция: модельная точка → пиксель в конкретном виде. */
fun modelToScreen(
    view: OrthoView,
    metrics: ViewMetrics,
    point: EditPoint,
): Pair<Float, Float> {
    val (ex, ey) = when (view) {
        OrthoView.FRONT -> point.modelX to point.modelY
        OrthoView.SIDE -> point.modelZ to point.modelY
        OrthoView.TOP -> point.modelX to point.modelZ
    }
    return (metrics.centerX + ex * metrics.pixelsPerUnit) to
        (metrics.centerY - ey * metrics.pixelsPerUnit)
}

/**
 * Найти ближайшую вершину к пикселю в пределах [radiusPx].
 *
 * Нужно для «клик рядом с точкой выбирает, а не создаёт новую». Радиус
 * в пикселях, не в модельных единицах: попадание мышью не должно зависеть
 * от масштаба вида.
 */
fun pickVertex(
    view: OrthoView,
    metrics: ViewMetrics,
    vertices: List<Vertex3D>,
    screenX: Float,
    screenY: Float,
    radiusPx: Float = 8f,
): Int? {
    var bestIndex: Int? = null
    var bestDist = radiusPx * radiusPx
    vertices.forEachIndexed { index, v ->
        val point = EditPoint(v.x, v.y, v.z)
        val (sx, sy) = modelToScreen(view, metrics, point)
        val dx = sx - screenX
        val dy = sy - screenY
        val dist = dx * dx + dy * dy
        if (dist <= bestDist) {
            bestDist = dist
            bestIndex = index
        }
    }
    return bestIndex
}

/** Результат попытки добавить ребро — чтобы UI мог показать причину отказа. */
sealed interface AddEdgeResult {
    data class Added(val edge: Edge) : AddEdgeResult

    /** Такое ребро уже есть (в любом направлении) — дубль не создаём. */
    data object Duplicate : AddEdgeResult

    /** Петля: вершина сама с собой. */
    data object SelfLoop : AddEdgeResult

    /** Индекс вне диапазона вершин. */
    data object InvalidIndex : AddEdgeResult
}

/**
 * Добавить ребро между вершинами [from] и [to].
 *
 * Повтор A→B или B→A не создаёт второе ребро: при отрисовке это дало бы
 * двойную линию и удвоило нагрузку на рендер без визуальной разницы.
 */
fun addEdge(
    model: WireModel,
    from: Int,
    to: Int,
): Pair<WireModel, AddEdgeResult> {
    if (from !in model.vertices.indices || to !in model.vertices.indices) {
        return model to AddEdgeResult.InvalidIndex
    }
    if (from == to) {
        return model to AddEdgeResult.SelfLoop
    }
    val exists = model.edges.any {
        (it.start == from && it.end == to) || (it.start == to && it.end == from)
    }
    if (exists) {
        return model to AddEdgeResult.Duplicate
    }
    val edge = Edge(from, to)
    return model.copy(edges = model.edges + edge) to AddEdgeResult.Added(edge)
}

// ── JSON ──────────────────────────────────────────────────────────────

/** Вершина в JSON редактора. Имена полей короткие — файл читают руками. */
data class VertexJson(
    @JsonProperty("x") val x: Float = 0f,
    @JsonProperty("y") val y: Float = 0f,
    @JsonProperty("z") val z: Float = 0f,
)

/** Ребро в JSON редактора. */
data class EdgeJson(
    @JsonProperty("start") val start: Int = 0,
    @JsonProperty("end") val end: Int = 0,
)

/**
 * Модель каркаса в JSON. Хранится в `content/models/<id>.json`.
 *
 * `id` есть в файле, а не только в имени: после `Save as...` файл может
 * называться иначе, и модель должна помнить, кто она.
 */
data class WireModelJson(
    @JsonProperty("id") val id: String = "",
    @JsonProperty("vertices") val vertices: List<VertexJson> = emptyList(),
    @JsonProperty("edges") val edges: List<EdgeJson> = emptyList(),
)

/** Общий маппер — тот же набор настроек, что в остальных источниках контента. */
private val modelMapper: ObjectMapper = ObjectMapper()
    .registerModule(KotlinModule.Builder().build())
    .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

/** Модель редактора → JSON-форма. */
fun WireModel.toJson(id: String): WireModelJson = WireModelJson(
    id = id,
    vertices = vertices.map { VertexJson(it.x, it.y, it.z) },
    edges = edges.map { EdgeJson(it.start, it.end) },
)

/**
 * JSON-форма → модель редактора.
 *
 * Рёбра с индексами вне диапазона **отбрасываются**, а не роняют импорт:
 * файл, собранный руками, часто содержит опечатку в одном ребре, и терять
 * из-за неё всю модель незачем.
 */
fun WireModelJson.toModel(): WireModel {
    val vs = vertices.map { Vertex3D(it.x, it.y, it.z) }
    val es = edges
        .filter { it.start in vs.indices && it.end in vs.indices && it.start != it.end }
        .map { Edge(it.start, it.end) }
        .distinctBy { if (it.start < it.end) it.start to it.end else it.end to it.start }
    return WireModel(vertices = vs, edges = es)
}

/** Сериализовать в читаемый JSON. */
fun WireModelJson.toJsonString(): String =
    modelMapper.writerWithDefaultPrettyPrinter().writeValueAsString(this)

/**
 * Разобрать JSON. Возвращает `null` при ошибке — вызывающий решает,
 * показать сообщение или продолжить. Исключение не бросается намеренно:
 * редактор не должен падать на опечатке в поле ввода.
 */
fun parseModelJson(text: String): WireModelJson? = try {
    modelMapper.readValue(text, WireModelJson::class.java)
} catch (e: Exception) {
    System.err.println("ModelEditor: import failed: ${e.message}")
    null
}
