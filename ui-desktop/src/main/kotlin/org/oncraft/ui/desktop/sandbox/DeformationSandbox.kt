package org.oncraft.ui.desktop.sandbox

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import org.oncraft.entity.model.SlotType
import androidx.compose.ui.geometry.Size
import org.oncraft.ui.desktop.SoundButton
import org.oncraft.ui.desktop.theme.DeformPivot
import org.oncraft.ui.desktop.theme.buildFrame
import org.oncraft.ui.desktop.theme.HologramShader
import org.oncraft.ui.desktop.theme.MountedModule
import org.oncraft.ui.desktop.theme.bomberModel
import org.oncraft.ui.desktop.theme.deform
import org.oncraft.ui.desktop.theme.detailForIconSize
import org.oncraft.ui.desktop.theme.interceptorModel
import org.oncraft.ui.desktop.theme.shipWithModules
import org.oncraft.ui.desktop.theme.wireModel

/**
 * Sandbox для подбора параметров деформации каркаса.
 *
 * ## Зачем отдельное окно
 *
 * Параметры `amplitude` / `frequency` / `phase` невозможно подобрать
 * «на глаз» в игре: там корабль мелкий, летит и одновременно стреляет.
 * Здесь — большая фигура, ползунки и предсказуемая анимация, чтобы
 * получить числа, которые потом переносятся в рендер как константы.
 *
 * ## Запуск
 *
 * ```
 * .\gradlew.bat :ui-desktop:runDeformationSandbox
 * ```
 *
 * ## Что важно для переноса в игру
 *
 * Время берётся **не** из wall clock, а из счётчика кадров, делённого на
 * целевой FPS. Это делает картинку воспроизводимой: те же параметры и тот
 * же тик дают ту же позу. В игре вместо `frameTime` будет
 * `tick / TickConfig.LOGIC_HZ`.
 */
fun main() = application {
    Window(onCloseRequest = ::exitApplication, title = "Deformation Sandbox") {
        DeformationSandboxScreen()
    }
}

private val BG = Color(0xFF070B12)
private val PANEL = Color(0xFF0D111A)
private val LINE = Color(0xFF3FD8FF)
/** Непрозрачный корпус: смотрящие вверх грани. */
private val SOLID_WHITE = Color(0xFFE8EDF2)
/** Непрозрачные крылья, нос, корма. */
private val SOLID_RED = Color(0xFFC4232B)
private val TEXT_DIM = Color(0xFF7A8FA6)

@Composable
fun DeformationSandboxScreen() {
    var amplitude by remember { mutableStateOf(0.12f) }
    var frequency by remember { mutableStateOf(3.0f) }
    var phase by remember { mutableStateOf(6.0f) }
    var pivot by remember { mutableStateOf(DeformPivot.ROOT) }
    var modelType by remember { mutableStateOf(SlotType.WEAPON) }
    var spin by remember { mutableStateOf(true) }
    // ACTIVITY Фаза 6: заливка граней и тир. Стенд существует ровно
    // для того, чтобы видеть результат 3D-роадмапа без запуска игры.
    var withFaces by remember { mutableStateOf(true) }
    // ПРОТОТИП SkSL: шейдерная подсветка под каркасом.
    var withShader by remember { mutableStateOf(true) }
    // Время анимации шейдера в СЕКУНДАХ, от тика — детерминизм.
    val shaderTime = (System.nanoTime() % 1_000_000_000_000L) / 1_000_000_000f
    var tier by remember { mutableStateOf(2) }
    // Мышиное вращение: углы накапливаются перетаскиванием.
    var dragAngle by remember { mutableStateOf(0f) }
    var dragTilt by remember { mutableStateOf(0f) }
    // Корабли: 0 — модули, 1 — истребитель, 2 — бомбардировщик, 3 — корабль из слотов.
    // Отдельно от modelType: корабль — не модуль, у него нет тира.
    var shipKind by remember { mutableStateOf(0) }
    // Доля целых модулей: ползунок показывает отрыв вживую.
    var intactModules by remember { mutableStateOf(0.6f) }

    // Время в секундах, но от счётчика кадров, а не от системных часов:
    // так поза воспроизводима при тех же настройках.
    var frame by remember { mutableStateOf(0L) }
    LaunchedEffect(Unit) {
        while (true) {
            withFrameMillis { }
            frame += 1
        }
    }
    val time = (frame % 100_000L).toFloat() / 60f

    Row(Modifier.fillMaxSize().background(BG)) {
        // ── Сцена ──────────────────────────────────────────────────────
        Box(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(24.dp)
                // Мышиное вращение: тянем вправо — модель крутится вокруг Y,
                // вверх-вниз — наклон по X. Оба угла накапливаются,
                // чтобы можно было докрутить любое положение.
                .pointerInput(Unit) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        dragAngle += dragAmount.x * 0.01f
                        dragTilt = (dragTilt + dragAmount.y * 0.01f)
                            .coerceIn(-1.4f, 1.4f)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            val angle = dragAngle + if (spin) time * 0.6f else 0.6f
            val base = remember(modelType, tier, shipKind, intactModules) {
                when (shipKind) {
                    1 -> interceptorModel(detail = detailForIconSize(96f))
                    2 -> bomberModel(detail = detailForIconSize(96f))
                    3 -> {
                        // Корабль из слотов: часть модулей «оторвана» ползунком.
                        val total = 6
                        val intact = (total * intactModules).toInt()
                        val modules = (0 until total).map { i ->
                            MountedModule(
                                slotType = if (i % 2 == 0) SlotType.WEAPON else SlotType.ENGINE,
                                durabilityRatio = if (i < intact) 1f else 0f,
                            )
                        }
                        shipWithModules(
                            hull = wireModel(SlotType.HULL, tier = tier),
                            modules = modules,
                            detail = detailForIconSize(96f),
                        )
                    }
                    else -> wireModel(modelType, tier = tier)
                }
            }
            val deformed = deform(
                vertices = base.vertices,
                time = time,
                amplitude = amplitude,
                frequency = frequency,
                phase = phase,
                pivot = pivot,
            )
            // deform меняет только вершины — рёбра и индексы остаются прежними.
            val frameData = buildFrame(
                model = base.copy(vertices = deformed),
                angleRad = angle,
                size = 620f,
                inset = 0.06f,
                tiltRad = dragTilt,
            )

            Canvas(Modifier.fillMaxSize()) {
                // Центрируем: buildFrame вписывает в квадрат size=620
                val ox = (size.width - 620f) / 2f
                val oy = (size.height - 620f) / 2f

                // ПРОТОТИП SkSL: шейдерная подсветка ПОД каркасом.
                //
                // Каркас (Wire3D) даёт форму — он рисуется как раньше.
                // Шейдер даёт «материю»: скан-линии, пульсацию, затухание.
                //
                // ПРОБЛЕМА, которую это лечит: раньше шейдер (alpha до 0.32)
                // и заливка граней (alpha до 0.48) накладывались друг на друга
                // и давали суммарно 0.65 — сплошное синее пятно вместо
                // объёмной модели. Плюс область 700×700 вылезала за модель (620).
                //
                // Теперь: область ровно по модели, шейдер слабее, и вместе
                // с гранями они не выходят за разумную плотность.
                if (withShader) {
                    HologramShader.draw(
                        scope = this,
                        topLeft = Offset(ox, oy),
                        size = Size(620f, 620f),
                        time = shaderTime,
                    )
                }

                // ACTIVITY Фаза 6: заливка граней ПЕРЕД линиями.
                // То же порядок, что в HologramIcon: контур ложится сверху.
                if (withFaces) {
                    frameData.faces.forEach { face ->
                        val points = face.points
                        if (points.size >= 3) {
                            val path = Path().apply {
                                moveTo(points[0].x + ox, points[0].y + oy)
                                for (i in 1 until points.size) {
                                    lineTo(points[i].x + ox, points[i].y + oy)
                                }
                                close()
                            }
                            // SOLID: непрозрачное тело с плоским затенением.
                            //
                            // Задние грани не видны не из-за альфы, а из-за
                            // backface culling в buildFrame: сюда доходят
                            // только обращённые к камере. Альфа = 1.
                            //
                            // Раскраска — правило по нормали, а не список:
                            // смотрим вверх → белый корпус, смотрим вбок →
                            // красное крыло. Так фракция читается силуэтом.
                            val lit = (face.normal.y * 0.5f + face.normal.z * 0.7f)
                                .coerceIn(-1f, 1f)
                            val base = if (face.normal.y > 0.35f) SOLID_WHITE else SOLID_RED
                            // flat shading: 0.55 — теневая грань, 1.0 — к свету.
                            val k = (0.70f + lit * 0.30f).coerceIn(0.55f, 1.0f)
                            drawPath(
                                path = path,
                                color = Color(
                                    red = base.red * k,
                                    green = base.green * k,
                                    blue = base.blue * k,
                                    alpha = 1f,
                                ),
                                style = androidx.compose.ui.graphics.drawscope.Fill,
                            )
                        }
                    }
                }

                // Три прохода по каждому ребру — как в `HologramIcon`:
                // широкий тусклый ореол, средний слой и яркое ядро.
                // Один проход читается как чертёж, три — как голограмма.
                frameData.edges.forEach { (a, b) ->
                    val p1 = Offset(a.x + ox, a.y + oy)
                    val p2 = Offset(b.x + ox, b.y + oy)
                    drawLine(LINE.copy(alpha = 0.07f), p1, p2, strokeWidth = 7f, cap = StrokeCap.Round)
                    drawLine(LINE.copy(alpha = 0.22f), p1, p2, strokeWidth = 3.2f, cap = StrokeCap.Round)
                    drawLine(LINE, p1, p2, strokeWidth = 1.6f, cap = StrokeCap.Round)
                }
                frameData.vertices.forEach { v ->
                    drawCircle(
                        color = LINE.copy(alpha = 0.7f),
                        radius = 2.2f,
                        center = Offset(v.x + ox, v.y + oy),
                        style = Stroke(width = 1f),
                    )
                }
            }
        }

        // ── Панель управления ──────────────────────────────────────────
        Column(
            Modifier
                .width(360.dp)
                .fillMaxHeight()
                .background(PANEL)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                "DEFORMATION SANDBOX",
                color = LINE,
                fontSize = 15.sp,
                fontFamily = FontFamily.Monospace,
            )
            Spacer(Modifier.height(8.dp))

            SliderRow(
                label = "Amplitude",
                value = amplitude,
                range = 0f..0.6f,
                onChange = { amplitude = it },
            )
            SliderRow(
                label = "Frequency",
                value = frequency,
                range = 0f..12f,
                onChange = { frequency = it },
            )
            SliderRow(
                label = "Phase",
                value = phase,
                range = 0f..20f,
                onChange = { phase = it },
            )
            // Доля целых модулей: 1 — всё на месте, 0 — всё оторвано.
            // Видно, что стирание геометрии — это «минус» нагрузка,
            // а не дополнительная работа.
            SliderRow(
                label = "Modules intact",
                value = intactModules,
                range = 0f..1f,
                onChange = { intactModules = it },
            )

            Spacer(Modifier.height(10.dp))
            Text("PIVOT", color = TEXT_DIM, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DeformPivot.entries.forEach { p ->
                    SoundButton(onClick = { pivot = p }) {
                        Text(
                            text = p.name,
                            color = if (pivot == p) Color.White else Color.Gray,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Text("SHIP", color = TEXT_DIM, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    0 to "MODULE",
                    1 to "INTERCEPTOR",
                    2 to "BOMBER",
                    3 to "LOADOUT",
                ).forEach { (kind, name) ->
                    SoundButton(onClick = { shipKind = kind }) {
                        Text(
                            text = name,
                            color = if (shipKind == kind) Color.White else Color.Gray,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Text("MODEL", color = TEXT_DIM, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            // Все девять типов: стенд показывает всё, что умеет wireModel.
            // Грани есть только у моделей с кубическими частями —
            // переключение withFaces показывает, где именно.
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    SlotType.WEAPON to "GUN",
                    SlotType.ENGINE to "ENG",
                    SlotType.HULL to "HULL",
                    SlotType.SPECIAL to "DRONE",
                ).forEach { (type, name) ->
                    SoundButton(onClick = { modelType = type }) {
                        Text(
                            text = name,
                            color = if (modelType == type) Color.White else Color.Gray,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    SlotType.SHIELD to "SHLD",
                    SlotType.REACTOR to "REACT",
                    SlotType.CARGO to "CARGO",
                    SlotType.FUEL to "FUEL",
                    SlotType.SCANNER to "SCAN",
                    SlotType.LOCATOR to "LOC",
                    SlotType.HULL to "HULL",
                ).forEach { (type, name) ->
                    SoundButton(onClick = { modelType = type }) {
                        Text(
                            text = name,
                            color = if (modelType == type) Color.White else Color.Gray,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            Text("TIER", color = TEXT_DIM, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (1..3).forEach { t ->
                    SoundButton(onClick = { tier = t }) {
                        Text(
                            text = "Mk$t",
                            color = if (tier == t) Color.White else Color.Gray,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }

            Spacer(Modifier.height(10.dp))
            SoundButton(onClick = { withFaces = !withFaces }) {
                Text(
                    text = if (withFaces) "FACES: ON" else "FACES: OFF",
                    color = if (withFaces) LINE else Color.Gray,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }

            Spacer(Modifier.height(10.dp))
            // ПРОТОТИП SkSL: переключатель шейдерной подсветки.
            SoundButton(onClick = { withShader = !withShader }) {
                Text(
                    text = if (withShader) "SHADER: ON" else "SHADER: OFF",
                    color = if (withShader) LINE else Color.Gray,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }

            Spacer(Modifier.height(10.dp))
            SoundButton(onClick = { spin = !spin }) {
                Text(if (spin) "Spin: ON" else "Spin: OFF", fontSize = 11.sp)
            }

            Spacer(Modifier.height(16.dp))
            Text(
                "Слои: shader=${if (withShader) 1 else 0} faces=${if (withFaces) 1 else 0}",
                color = TEXT_DIM,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
            )
            Text(
                "Время: ${"%.2f".format(time)}s",
                color = TEXT_DIM,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
            )
            Text(
                "Вершин: ${wireModel(modelType, tier).vertices.size}",
                color = TEXT_DIM,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
            )
            // Цена кадра в вызовах — тот же счётчик, что в HologramCost,
            // чтобы стенд показывал не только картинку, но и стоимость.
            Text(
                "Вызовов: ${org.oncraft.ui.desktop.theme.HologramCost.opsFor(modelType, tier, hovered = false, withFaces = withFaces)}",
                color = TEXT_DIM,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
            )
        }
    }
}

@Composable
private fun SliderRow(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(label, color = TEXT_DIM, fontSize = 11.sp, fontFamily = FontFamily.Monospace)
            Text(
                "%.2f".format(value),
                color = LINE,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
            )
        }
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            modifier = Modifier.fillMaxWidth().height(28.dp),
        )
    }
}
