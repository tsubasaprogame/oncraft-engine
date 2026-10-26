package org.oncraft.ui.desktop.sandbox

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import org.oncraft.ui.desktop.SoundButton
import org.oncraft.ui.desktop.theme.Edge
import org.oncraft.ui.desktop.theme.Vertex3D
import org.oncraft.ui.desktop.theme.WireModel
import org.oncraft.ui.desktop.theme.buildFrame
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import javax.swing.JFileChooser
import javax.swing.SwingUtilities

/**
 * Редактор 3D-каркасов: три ортопроекции плюс общая 3D-вьюха.
 *
 * ## Зачем три вида
 *
 * Один 3D-вид не даёт поставить точку точно: клик мышью задаёт два экранных
 * числа, а у точки их три. Поэтому клик в ортопроекции задаёт **две** оси,
 * а третья берётся из последнего значения — так точка из Front попадает на
 * ту же глубину, что и предыдущая, и её видно в Side на нужной высоте.
 *
 * ## Запуск
 *
 * ```
 * .\gradlew.bat :ui-desktop:runModelEditor
 * ```
 */
fun main() = application {
    Window(onCloseRequest = ::exitApplication, title = "Model Editor") {
        ModelEditorScreen()
    }
}

private val BG = Color(0xFF070B12)
private val PANEL = Color(0xFF0D111A)
private val LINE = Color(0xFF3FD8FF)
private val TEXT_DIM = Color(0xFF7A8FA6)
private val SIDE_LINE = Color(0xFF0090A8)
private val TOP_LINE = Color(0xFF007A8F)
private val SELECTED = Color(0xFFFFD54F)
private val GRID = Color(0xFF16202E)

private const val MODEL_PX_PER_UNIT = 260f
private const val PICK_RADIUS_PX = 8f

@Composable
fun ModelEditorScreen(animateSpin: Boolean = true) {
    var modelId by remember { mutableStateOf("my_ship") }
    var model by remember { mutableStateOf(WireModel(emptyList(), emptyList())) }
    var selected by remember { mutableStateOf<Int?>(null) }
    var connectFrom by remember { mutableStateOf<Int?>(null) }
    var connectMode by remember { mutableStateOf(false) }
    var carried by remember { mutableStateOf(EditPoint(0f, 0f, 0f)) }
    var jsonText by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var spin by remember { mutableStateOf(true) }
    var frame by remember { mutableStateOf(0L) }

    // Анимация вращения включается параметром: в UI-тестах бесконечный
    // цикл кадров не даёт waitForIdle() завершиться и тест висит.
    LaunchedEffect(animateSpin) {
        if (!animateSpin) return@LaunchedEffect
        while (true) {
            withFrameMillis { }
            frame += 1
        }
    }
    val time = (frame % 100_000L).toFloat() / 60f

    Row(Modifier.fillMaxSize().background(BG)) {
        // ── Четыре вида 2×2 ────────────────────────────────────────────
        Column(Modifier.weight(1f).fillMaxHeight().padding(12.dp)) {
            Row(Modifier.weight(1f).fillMaxWidth()) {
                OrthoPane(
                    title = "FRONT",
                    view = OrthoView.FRONT,
                    model = model,
                    selected = selected,
                    line = LINE,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onTap = { x, y, metrics ->
                        handleTap(OrthoView.FRONT, metrics, x, y, model, connectMode, connectFrom, carried) { outcome ->
                            outcome.model?.let { model = it }
                            outcome.carried?.let { carried = it }
                            if (outcome.clearConnectFrom) {
                                connectFrom = null
                            } else {
                                outcome.connectFrom?.let { connectFrom = it }
                            }
                            outcome.selected?.let { selected = it }
                        }
                    },
                )
                Spacer(Modifier.width(8.dp))
                OrthoPane(
                    title = "SIDE",
                    view = OrthoView.SIDE,
                    model = model,
                    selected = selected,
                    line = SIDE_LINE,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onTap = { x, y, metrics ->
                        handleTap(OrthoView.SIDE, metrics, x, y, model, connectMode, connectFrom, carried) { outcome ->
                            outcome.model?.let { model = it }
                            outcome.carried?.let { carried = it }
                            if (outcome.clearConnectFrom) {
                                connectFrom = null
                            } else {
                                outcome.connectFrom?.let { connectFrom = it }
                            }
                            outcome.selected?.let { selected = it }
                        }
                    },
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.weight(1f).fillMaxWidth()) {
                OrthoPane(
                    title = "TOP",
                    view = OrthoView.TOP,
                    model = model,
                    selected = selected,
                    line = TOP_LINE,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onTap = { x, y, metrics ->
                        handleTap(OrthoView.TOP, metrics, x, y, model, connectMode, connectFrom, carried) { outcome ->
                            outcome.model?.let { model = it }
                            outcome.carried?.let { carried = it }
                            if (outcome.clearConnectFrom) {
                                connectFrom = null
                            } else {
                                outcome.connectFrom?.let { connectFrom = it }
                            }
                            outcome.selected?.let { selected = it }
                        }
                    },
                )
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    val angle = if (spin) time * 0.5f else 0.5f
                    val frameData = buildFrame(model, angle, size = 420f, inset = 0.08f)
                    Canvas(Modifier.fillMaxSize()) {
                        val ox = (size.width - 420f) / 2f
                        val oy = (size.height - 420f) / 2f
                        frameData.edges.forEach { (a, b) ->
                            drawLine(
                                LINE,
                                Offset(a.x + ox, a.y + oy),
                                Offset(b.x + ox, b.y + oy),
                                1.6f,
                                cap = StrokeCap.Round,
                            )
                        }
                        frameData.vertices.forEach { v ->
                            drawCircle(LINE.copy(alpha = 0.7f), 2.2f, Offset(v.x + ox, v.y + oy))
                        }
                    }
                }
            }
        }

        // ── Панель управления ──────────────────────────────────────────
        Column(
            Modifier
                .width(360.dp)
                .fillMaxHeight()
                .background(PANEL)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text("MODEL EDITOR", color = LINE, fontSize = 14.sp, fontFamily = FontFamily.Monospace)
            Text("id:", color = TEXT_DIM, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            EditField(modelId, Modifier.fillMaxWidth()) { modelId = it }

            Spacer(Modifier.height(8.dp))
            Text(
                "вершин: ${model.vertices.size} · рёбер: ${model.edges.size}",
                color = TEXT_DIM, fontSize = 11.sp, fontFamily = FontFamily.Monospace,
            )
            Text(
                if (selected != null) "выбрана: #$selected" else "ничего не выбрано",
                color = if (selected != null) SELECTED else TEXT_DIM,
                fontSize = 11.sp, fontFamily = FontFamily.Monospace,
            )

            Spacer(Modifier.height(8.dp))
            Text("РЕЖИМ", color = TEXT_DIM, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            SoundButton(onClick = {
                connectMode = !connectMode
                connectFrom = null
            }) {
                Text(
                    if (connectMode) "Соединять: ВКЛ" else "Соединять: ВЫКЛ",
                    fontSize = 11.sp, color = if (connectMode) SELECTED else Color.Gray,
                )
            }
            Text(
                if (connectFrom != null) "ждёт вторую точку (#$connectFrom)" else "клик по точке A, затем B",
                color = TEXT_DIM, fontSize = 10.sp, fontFamily = FontFamily.Monospace,
            )

            Spacer(Modifier.height(8.dp))
            Text("ТОЧКА", color = TEXT_DIM, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            NumberRow("X", carried.modelX) { carried = carried.copy(modelX = it) }
            NumberRow("Y", carried.modelY) { carried = carried.copy(modelY = it) }
            NumberRow("Z", carried.modelZ) { carried = carried.copy(modelZ = it) }
            SoundButton(onClick = {
                model = model.copy(vertices = model.vertices + Vertex3D(carried.modelX, carried.modelY, carried.modelZ))
                selected = model.vertices.lastIndex
            }) { Text("Добавить по числам", fontSize = 11.sp) }

            Spacer(Modifier.height(8.dp))
            SoundButton(onClick = {
                selected?.let { idx ->
                    if (idx in model.vertices.indices) {
                        val vs = model.vertices.toMutableList()
                        vs[idx] = Vertex3D(carried.modelX, carried.modelY, carried.modelZ)
                        model = model.copy(vertices = vs)
                    }
                }
            }) { Text("Применить к выбранной", fontSize = 11.sp) }

            SoundButton(onClick = {
                model = removeVertex(model, selected)
                selected = null
            }) { Text("Удалить точку", fontSize = 11.sp) }

            SoundButton(onClick = {
                if (selected != null) {
                    model = model.copy(edges = model.edges.filterIndexed { i, _ -> i != selected })
                    selected = null
                }
            }) { Text("Удалить ребро", fontSize = 11.sp) }

            Spacer(Modifier.height(10.dp))
            Text("ФАЙЛ", color = TEXT_DIM, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            SoundButton(onClick = {
                jsonText = model.toJson(modelId).toJsonString()
                status = "exported"
            }) { Text("Export → текст", fontSize = 11.sp) }

            SoundButton(onClick = {
                val parsed = parseModelJson(jsonText)
                if (parsed == null) {
                    status = "ошибка JSON"
                } else {
                    model = parsed.toModel()
                    if (parsed.id.isNotBlank()) modelId = parsed.id
                    selected = null
                    status = "импортировано ${parsed.vertices.size} вершин"
                }
            }) { Text("Import ← текст", fontSize = 11.sp) }

            SoundButton(onClick = {
                status = saveModel(model, modelId, null)
            }) { Text("Save в content/models", fontSize = 11.sp) }

            SoundButton(onClick = {
                val chosen = choosePath(modelId)
                status = if (chosen == null) "отменено" else saveModel(model, modelId, chosen)
            }) { Text("Save as...", fontSize = 11.sp) }

            SoundButton(onClick = { spin = !spin }) {
                Text(if (spin) "Spin: ON" else "Spin: OFF", fontSize = 11.sp)
            }

            Spacer(Modifier.height(8.dp))
            Text(status, color = TEXT_DIM, fontSize = 10.sp, fontFamily = FontFamily.Monospace)

            Spacer(Modifier.height(10.dp))
            Text("JSON", color = TEXT_DIM, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            BasicTextField(
                value = jsonText,
                onValueChange = { jsonText = it },
                textStyle = TextStyle(color = Color(0xFFD6E4F0), fontSize = 10.sp, fontFamily = FontFamily.Monospace),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(200.dp)
                    .background(Color(0xFF131F33))
                    .padding(6.dp),
            )
        }
    }
}

/** Что делать после клика — вынесено, чтобы три вида не дублировали логику. */
private data class TapOutcome(
    val model: WireModel? = null,
    val selected: Int? = null,
    val carried: EditPoint? = null,
    val connectFrom: Int? = null,
    val clearConnectFrom: Boolean = false,
)

private fun handleTap(
    view: OrthoView,
    metrics: ViewMetrics,
    screenX: Float,
    screenY: Float,
    model: WireModel,
    connectMode: Boolean,
    connectFrom: Int?,
    carried: EditPoint,
    apply: (TapOutcome) -> Unit,
) {
    val hit = pickVertex(view, metrics, model.vertices, screenX, screenY, PICK_RADIUS_PX)
    if (hit != null) {
        if (!connectMode) {
            val v = model.vertices[hit]
            apply(TapOutcome(selected = hit, carried = EditPoint(v.x, v.y, v.z)))
            return
        }
        if (connectFrom == null) {
            apply(TapOutcome(selected = hit, connectFrom = hit))
        } else {
            val (newModel, _) = addEdge(model, connectFrom, hit)
            apply(TapOutcome(model = newModel, connectFrom = null, clearConnectFrom = true))
        }
        return
    }
    if (connectMode) return
    val point = screenToModel(view, metrics, screenX, screenY, carried)
    val newModel = model.copy(
        vertices = model.vertices + Vertex3D(point.modelX, point.modelY, point.modelZ),
    )
    apply(TapOutcome(model = newModel, selected = newModel.vertices.lastIndex, carried = point))
}

private fun removeVertex(model: WireModel, index: Int?): WireModel {
    if (index == null || index !in model.vertices.indices) return model
    val vs = model.vertices.filterIndexed { i, _ -> i != index }
    // Индексы выше удалённого сдвигаются на единицу, иначе рёбра укажут не туда.
    val es = model.edges.mapNotNull { e ->
        when {
            e.start == index || e.end == index -> null
            else -> Edge(
                start = if (e.start > index) e.start - 1 else e.start,
                end = if (e.end > index) e.end - 1 else e.end,
            )
        }
    }
    return WireModel(vs, es)
}

private fun saveModel(model: WireModel, id: String, explicit: Path?): String {
    val target = explicit ?: run {
        val dir = Paths.get("content", "models")
        return try {
            Files.createDirectories(dir)
            val file = dir.resolve("$id.json")
            Files.writeString(file, model.toJson(id).toJsonString(), Charsets.UTF_8)
            "сохранено: $file"
        } catch (e: Exception) {
            "ошибка: ${e.message}"
        }
    }
    return try {
        target.parent?.let { Files.createDirectories(it) }
        Files.writeString(target, model.toJson(id).toJsonString(), Charsets.UTF_8)
        "сохранено: $target"
    } catch (e: Exception) {
        "ошибка: ${e.message}"
    }
}

private fun choosePath(defaultId: String): Path? {
    var result: Path? = null
    SwingUtilities.invokeAndWait {
        val chooser = JFileChooser()
        chooser.selectedFile = java.io.File("$defaultId.json")
        if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) {
            result = chooser.selectedFile.toPath()
        }
    }
    return result
}

@Composable
private fun OrthoPane(
    title: String,
    view: OrthoView,
    model: WireModel,
    selected: Int?,
    line: Color,
    modifier: Modifier,
    onTap: (Float, Float, ViewMetrics) -> Unit,
) {
    var metrics by remember { mutableStateOf(ViewMetrics(300f, 300f, MODEL_PX_PER_UNIT)) }
    Box(modifier.background(PANEL)) {
        Canvas(
            Modifier.fillMaxSize().pointerInput(view, model, selected) {
                detectTapGestures { offset ->
                    onTap(offset.x, offset.y, metrics)
                }
            },
        ) {
            metrics = ViewMetrics(size.width, size.height, MODEL_PX_PER_UNIT)
            // Сетка по центру — визуальная опора для глаза.
            val step = MODEL_PX_PER_UNIT / 4f
            var gx = metrics.centerX % step
            while (gx < size.width) {
                drawLine(GRID, Offset(gx, 0f), Offset(gx, size.height), 1f)
                gx += step
            }
            var gy = metrics.centerY % step
            while (gy < size.height) {
                drawLine(GRID, Offset(0f, gy), Offset(size.width, gy), 1f)
                gy += step
            }
            model.edges.forEach { e ->
                val a = model.vertices.getOrNull(e.start) ?: return@forEach
                val b = model.vertices.getOrNull(e.end) ?: return@forEach
                val (ax, ay) = modelToScreen(view, metrics, EditPoint(a.x, a.y, a.z))
                val (bx, by) = modelToScreen(view, metrics, EditPoint(b.x, b.y, b.z))
                drawLine(line, Offset(ax, ay), Offset(bx, by), 1.4f, cap = StrokeCap.Round)
            }
            model.vertices.forEachIndexed { i, v ->
                val (px, py) = modelToScreen(view, metrics, EditPoint(v.x, v.y, v.z))
                val isSel = i == selected
                drawCircle(
                    color = if (isSel) SELECTED else line,
                    radius = if (isSel) 5f else 3f,
                    center = Offset(px, py),
                )
            }
        }
        Text(
            title,
            color = TEXT_DIM,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.padding(6.dp),
        )
    }
}

@Composable
private fun NumberRow(label: String, value: Float, onChange: (Float) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = TEXT_DIM, fontSize = 11.sp, fontFamily = FontFamily.Monospace,
            modifier = Modifier.width(16.dp))
        EditField(
            text = "%.3f".format(value),
            modifier = Modifier.weight(1f),
        ) { txt -> txt.toFloatOrNull()?.let(onChange) }
    }
}

@Composable
private fun EditField(text: String, modifier: Modifier, onChange: (String) -> Unit) {
    BasicTextField(
        value = text,
        onValueChange = onChange,
        singleLine = true,
        textStyle = TextStyle(color = Color(0xFFD6E4F0), fontSize = 11.sp, fontFamily = FontFamily.Monospace),
        modifier = modifier.background(Color(0xFF131F33)).padding(4.dp),
    )
}
