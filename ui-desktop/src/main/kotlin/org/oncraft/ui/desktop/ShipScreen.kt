package org.oncraft.ui.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.blueprint.model.ModuleBlueprint
import org.oncraft.core.hex.HexGeometry
import org.oncraft.entity.model.Slot
import org.oncraft.ship.model.ShipInstance

/**
 * TD-52 Фаза 1: read-only экран корабля.
 * Показывает характеристики, слоты, установленные модули.
 * Без install/uninstall — это Фаза 2.
 */
@Composable
fun ShipScreen(
    ship: ShipInstance,
    modules: Map<String, ModuleBlueprint>,
    inventory: org.oncraft.inventory.model.Inventory,
    onInstall: (slotIndex: Int, instanceId: String) -> Unit,
    onUninstall: (slotIndex: Int) -> Unit,
    onSwap: (slotIndex: Int, newInstanceId: String) -> Unit,
    onUnlock: (slotIndex: Int) -> Unit,
    unlockError: String? = null,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
        // TD-52 Ф2d: root-координаты каждого inventory item (обновляется при layout).
        val itemRootPositions = remember { mutableStateMapOf<String, Offset>() }
        var screenBounds by remember { mutableStateOf<Rect?>(null) }
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0B1020))
            .onGloballyPositioned { coords ->
                screenBounds = coords.boundsInRoot()
            },
    ) {
        // TD-52 Ф2c: click-select state.
        var selectedSlot by remember { mutableStateOf<Int?>(null) }
        var selectedModule by remember { mutableStateOf<String?>(null) }
        // TD-52 Ф2d: drag-and-drop state (инфраструктура, пока не используется).
        var dragItemId by remember { mutableStateOf<String?>(null) }
        var dragPosition by remember { mutableStateOf(Offset.Zero) }
        var canvasBounds by remember { mutableStateOf<Rect?>(null) }
        val density = LocalDensity.current
        // TD-52 Ф2c: логика клика по слоту.
        // - Если выбран модуль в inventory: пытаемся install.
        // - Иначе, если слот занят: uninstall.
        // - Иначе: toggle выделения слота.
        val handleSlotClick: (Int) -> Unit = { index ->
            val slot = ship.slots.firstOrNull { it.index == index }
            if (slot != null) {
                // TD-52 Ф3: locked slot → unlock attempt.
                if (slot.locked && slot.unlockCost != null) {
                    onUnlock(slot.index)
                } else if (selectedModule != null) {
                    val modInstanceId = selectedModule!!
                    val moduleBp = inventory.find(modInstanceId)?.templateId?.let { modules[it] }
                    val typeMatch = moduleBp != null && moduleBp.type == slot.type
                    when {
                        !typeMatch -> selectedModule = null
                        slot.isEmpty -> {
                            onInstall(slot.index, modInstanceId)
                            selectedModule = null
                            selectedSlot = null
                        }
                        else -> {
                            onSwap(slot.index, modInstanceId)
                            selectedModule = null
                            selectedSlot = null
                        }
                    }
                } else if (!slot.isEmpty) {
                    onUninstall(slot.index)
                    selectedSlot = null
                } else {
                    selectedSlot = if (selectedSlot == index) null else index
                }
            }
        }
        Row(modifier = Modifier.fillMaxSize()) {
            // ЛЕВАЯ ЧАСТЬ — корабль (существующий контент без изменений)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(32.dp),
                verticalArrangement = Arrangement.Top,
            ) {
                // Заголовок + Назад
                SoundButton(onClick = onBack) {
                    Text("\u2190 Назад")
                }
                Spacer(Modifier.height(24.dp))

                Text(
                    text = ship.name,
                    color = Color(0xFFFFC107),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = ship.templateId,
                    color = Color(0xFF90A4AE),
                    fontSize = 12.sp,
                )
                Spacer(Modifier.height(24.dp))

                // Характеристики
                Text("Характеристики", color = Color(0xFFB0BEC5), fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                StatRow("Корпус", "${ship.hullHp} / ${ship.maxHullHp}")
                StatRow("Щит", "${ship.shieldHp} / ${ship.maxShieldHp}")
                StatRow("Топливо", "${ship.fuel} / ${ship.maxFuel}")
                StatRow("Трюм", "${ship.cargoCapacity}")
                StatRow("Скорость", "${ship.speed}")
                Spacer(Modifier.height(24.dp))

                // Слоты (без заголовка — размер виден по сетке)
                Spacer(Modifier.height(4.dp))
                ShipCanvas(
                    ship = ship,
                    modules = modules,
                    selectedSlot = selectedSlot,
                    onSlotClick = handleSlotClick,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = true)
                        .onGloballyPositioned { coords ->
                            canvasBounds = coords.boundsInRoot()
                        },
                )

                if (unlockError != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = unlockError,
                        color = Color(0xFFFF7043),
                        fontSize = 13.sp,
                    )
                }
            }

            // ПРАВАЯ ЧАСТЬ — inventory panel (TD-52 Ф2b + Ф2c)
            Column(
                modifier = Modifier
                    .width(320.dp)
                    .fillMaxHeight()
                    .background(Color(0xFF0F172A))
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                val items = inventory.all()
                val moduleItems = items.filter { modules.containsKey(it.templateId) }
                val otherItems = items.filterNot { modules.containsKey(it.templateId) }

                Text(
                    "Инвентарь (${items.size})",
                    color = Color(0xFFB0BEC5),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(12.dp))

                if (items.isEmpty()) {
                    Text("(пусто)", color = Color(0xFF78909C), fontSize = 13.sp)
                } else {
                    if (moduleItems.isNotEmpty()) {
                        Text("Модули", color = Color(0xFF90A4AE), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        moduleItems.forEach { item ->
                            val bpName = modules[item.templateId]?.name ?: item.templateId
                            val countSuffix = if (item.count > 1) " ×${item.count}" else ""
                            val isSelected = selectedModule == item.id
                            Text(
                                "\u25C6 $bpName$countSuffix",
                                color = if (isSelected) Color(0xFFFFC107) else Color(0xFFE0E0E0),
                                fontSize = 13.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { selectedModule = if (isSelected) null else item.id }
                                    .pointerInput(item.id) {
                                        detectDragGestures(
                                            onDragStart = { offset ->
                                                val itemTopLeft = itemRootPositions[item.id] ?: Offset.Zero
                                                val screenTopLeft = screenBounds?.topLeft ?: Offset.Zero
                                                dragItemId = item.id
                                                // Компенсация: boundsInRoot относительно всего окна, ghost
                                                // рисуется в ShipScreen Box → вычитаем верхнюю границу.
                                                dragPosition = itemTopLeft - screenTopLeft + offset
                                                println("[DND] drag start: ${item.id} at $dragPosition")
                                            },
                                            onDragEnd = {
                                                println("[DND] drag end: ${item.id}")
                                                // TD-52 Ф2d: hit-test слотов при drop.
                                                val cb = canvasBounds
                                                val sb = screenBounds
                                                if (cb != null && sb != null) {
                                                    val px = dragPosition.x
                                                    val py = dragPosition.y
                                                    // Canvas center в ShipScreen-координатах.
                                                    val canvasCx = (cb.left - sb.left) + cb.width / 2f
                                                    val canvasCy = (cb.top - sb.top) + cb.height / 2f
                                                    // dp-размеры canvas.
                                                    val d = density.density
                                                    val canvasWidthDp = cb.width / d
                                                    val canvasHeightDp = cb.height / d
                                                    // Тот же расчёт, что в ShipCanvas.
                                                    val maxRing = ship.slots.maxOfOrNull { s ->
                                                        maxOf(kotlin.math.abs(s.x), kotlin.math.abs(s.y), kotlin.math.abs(s.x + s.y))
                                                    } ?: 1
                                                    val xUnits = 1.5f * maxRing + 1f
                                                    val yUnits = 1.732f * (maxRing + 0.5f)
                                                    val hexRadiusDp = minOf(
                                                        canvasWidthDp / (2f * xUnits),
                                                        canvasHeightDp / (2f * yUnits),
                                                    ).coerceAtMost(80f)
                                                    val hexRadiusPx = hexRadiusDp * d
                                                    // Поиск слота под курсором.
                                                    val hitSlot = ship.slots.firstOrNull { slot ->
                                                        val r = hexRadiusPx * slot.size
                                                        val (dx, dy) = HexGeometry.axialToPixel(slot.x, slot.y, r)
                                                        val slotCx = canvasCx + dx
                                                        val slotCy = canvasCy + dy
                                                        val distX = px - slotCx
                                                        val distY = py - slotCy
                                                        distX * distX + distY * distY < r * r
                                                    }
                                                    if (hitSlot != null && !hitSlot.locked) {
                                                        val moduleBp = inventory.find(item.id)?.templateId?.let { modules[it] }
                                                        if (moduleBp != null && moduleBp.type == hitSlot.type) {
                                                            if (hitSlot.isEmpty) {
                                                                println("[DND] drop install → slot ${hitSlot.index}")
                                                                onInstall(hitSlot.index, item.id)
                                                            } else {
                                                                println("[DND] drop swap → slot ${hitSlot.index}")
                                                                onSwap(hitSlot.index, item.id)
                                                            }
                                                        }
                                                    }
                                                }
                                                dragItemId = null
                                                dragPosition = Offset.Zero
                                            },
                                            onDragCancel = {
                                                println("[DND] drag cancel: ${item.id}")
                                                dragItemId = null
                                                dragPosition = Offset.Zero
                                            },
                                        ) { change, dragAmount ->
                                            change.consume()
                                            dragPosition += dragAmount
                                        }
                                    }
                                    .onGloballyPositioned { coords ->
                                        itemRootPositions[item.id] = coords.boundsInRoot().topLeft
                                    }
                                    .padding(vertical = 2.dp),
                            )
                        }
                    }
                    if (otherItems.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        Text("Прочее", color = Color(0xFF90A4AE), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        otherItems.forEach { item ->
                            val displayName = item.customName ?: item.templateId
                            val countSuffix = if (item.count > 1) " ×${item.count}" else ""
                            Text(
                                "\u25CF $displayName$countSuffix",
                                color = Color(0xFFB0BEC5),
                                fontSize = 13.sp,
                                modifier = Modifier.padding(vertical = 2.dp),
                            )
                        }
                    }
                }
            }
        }

        // TD-52 Ф2d: ghost-item (перетаскиваемый элемент).
        if (dragItemId != null) {
            val ghostItem = inventory.find(dragItemId!!)
            if (ghostItem != null) {
                val ghostName = modules[ghostItem.templateId]?.name ?: ghostItem.templateId
                Box(
                    modifier = Modifier
                        .offset { IntOffset(
                            dragPosition.x.toInt(),
                            dragPosition.y.toInt(),
                        ) }
                        .background(Color(0xCC1F3A2E), shape = RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = "\u25C6 $ghostName",
                        color = Color.White,
                        fontSize = 12.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun StatRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, color = Color(0xFF90A4AE), fontSize = 13.sp, modifier = Modifier.padding(end = 8.dp))
        Text(value, color = Color(0xFFE0E0E0), fontSize = 13.sp)
    }
}

/**
 * TD-52 Ф1b: hex-рендер слотов вокруг корпуса.
 * Корпус в (0,0) axial. Слоты — flat-top hex.
 * Цвета унифицированы: outline меняется по состоянию (пусто/занято/locked).
 */
@Composable
private fun ShipCanvas(
    ship: ShipInstance,
    modules: Map<String, ModuleBlueprint>,
    selectedSlot: Int? = null,
    onSlotClick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Максимальный axial радиус среди слотов — от него зависят размеры сетки.
    val maxRing = ship.slots.maxOfOrNull { slot ->
        maxOf(kotlin.math.abs(slot.x), kotlin.math.abs(slot.y), kotlin.math.abs(slot.x + slot.y))
    } ?: 1

    BoxWithConstraints(
        modifier = modifier.background(Color(0xFF111827)),
        contentAlignment = Alignment.Center,
    ) {
        val widthDp = maxWidth.value
        val heightDp = maxHeight.value
        // Flat-top: extent по x = 1.5 * N + 1 (единиц hexSize),
        // extent по y = sqrt(3) * (N + 0.5).
        val xUnits = 1.5f * maxRing + 1f
        val yUnits = 1.732f * (maxRing + 0.5f)
        // Ограничение сверху (80dp), иначе для ring 1 гексы становятся огромными.
        val hexRadiusDp = minOf(
            widthDp / (2f * xUnits),
            heightDp / (2f * yUnits),
        ).coerceAtMost(80f)

        // Слой 1: рисование
        Canvas(Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val hexRadiusPx = hexRadiusDp.dp.toPx()

            // Корпус — квадрат-плейсхолдер, пропорционален гексу.
            val bodyHalf = hexRadiusPx * 0.7f
            drawRect(
                color = Color(0xFF37474F),
                topLeft = Offset(cx - bodyHalf, cy - bodyHalf),
                size = Size(bodyHalf * 2f, bodyHalf * 2f),
            )

            // Слоты
            ship.slots.forEach { slot ->
                val r = hexRadiusPx * slot.size
                val (dx, dy) = HexGeometry.axialToPixel(slot.x, slot.y, r)
                val hx = cx + dx
                val hy = cy + dy
                val verts = HexGeometry.hexVertices(hx, hy, r)
                val path = Path().apply {
                    moveTo(verts[0].first, verts[0].second)
                    for (i in 1 until verts.size) lineTo(verts[i].first, verts[i].second)
                    close()
                }
                val fill = when {
                    slot.locked -> Color(0xFF1A1F26)
                    slot.isEmpty -> Color(0xFF0F172A)
                    else -> Color(0xFF1F3A2E)
                }
                val isSelected = slot.index == selectedSlot
                val stroke = when {
                    isSelected -> Color(0xFFFFC107)
                    slot.locked -> Color(0xFF37474F)
                    slot.isEmpty -> Color(0xFF546E7A)
                    else -> Color(0xFF90A4AE)
                }
                drawPath(path, color = fill)
                drawPath(path, color = stroke, style = Stroke(width = if (isSelected) 3f else 2f))
            }
        }

        // Слой 2: клики
        ship.slots.forEach { slot ->
            val r = hexRadiusDp * slot.size
            val (dx, dy) = HexGeometry.axialToPixel(slot.x, slot.y, r)
            Box(
                modifier = Modifier
                    .offset(x = dx.dp, y = dy.dp)
                    .size((r * 2f).dp)
                    .clickable { onSlotClick(slot.index) },
            )
        }
    }
}
