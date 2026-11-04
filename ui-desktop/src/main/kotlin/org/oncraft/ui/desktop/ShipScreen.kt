package org.oncraft.ui.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.blueprint.model.ModuleBlueprint
import org.oncraft.core.hex.HexGeometry
import org.oncraft.entity.model.Slot
import org.oncraft.ship.model.ShipInstance

/**
 * TD-52 Ф2d-ext: источник drag-and-drop.
 * FromInventory — item из inventory panel.
 * FromSlot — модуль, установленный в слоте.
 */
private sealed interface DragSource {
    data class FromInventory(val instanceId: String) : DragSource
    data class FromSlot(val slotIndex: Int) : DragSource
}

/**
 * TD-52 Фаза 1: read-only экран корабля.
 * Показывает характеристики, слоты, установленные модули.
 * Без install/uninstall — это Фаза 2.
 */
@Composable
fun ShipScreen(
    ship: ShipInstance,
    modules: Map<String, ModuleBlueprint>,
    inventory: org.oncraft.inventory.model.Inventory? = null,
    onInstall: (slotIndex: Int, instanceId: String) -> Unit = { _, _ -> },
    onUninstall: (slotIndex: Int) -> Unit = { _ -> },
    onSwap: (slotIndex: Int, newInstanceId: String) -> Unit = { _, _ -> },
    onMoveModule: (fromIndex: Int, toIndex: Int) -> Unit = { _, _ -> },
    onUnlock: (slotIndex: Int) -> Unit = { _ -> },
    /** Снять корпус (только в доке — контролируется `canChangeHull`). */
    onRemoveHull: () -> Unit = {},
    /** Надеть корпус из инвентаря (только в доке). */
    onInstallHull: (instanceId: String) -> Unit = {},
    /** Можно ли менять корпус: станция/планета/луна. */
    canChangeHull: Boolean = false,
    /** Сменить выделение энергии у модуля в слоте (проценты, 0..200). */
    onSetAllocation: (slotIndex: Int, allocation: Int) -> Unit = { _, _ -> },
    /** Включить/выключить модуль. */
    onToggleModule: (slotIndex: Int, enabled: Boolean) -> Unit = { _, _ -> },
    /** Бюджет реактора: суммарная ёмкость и текущий запрос. */
    energyCapacity: Int = 0,
    energyDemand: Int = 0,
    /** Прочность модуля по инстансу; `null` = не отслеживается. */
    instanceDurability: ((String) -> Int?)? = null,
    readOnly: Boolean = false,
    unlockError: String? = null,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
        // TD-52 Ф2d: root-координаты каждого inventory item (обновляется при layout).
        val itemRootPositions = remember { mutableStateMapOf<String, Offset>() }
        // TD-52 Ф2d-ext: root-координаты слотов (для drag из слота).
        val slotRootPositions = remember { mutableStateMapOf<Int, Offset>() }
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
        var dragPosition by remember { mutableStateOf(Offset.Zero) }
        var canvasBounds by remember { mutableStateOf<Rect?>(null) }
        // TD-52 Ф2d-ext: bounds inventory panel для drop slot→inventory.
        var panelBounds by remember { mutableStateOf<Rect?>(null) }
        // TD-52-ext-fix: подсветка панели при наведении drag.
        var panelHighlighted by remember { mutableStateOf(false) }
        // TD-52 Ф2d-ext: источник drag (inventory ИЛИ slot).
        var dragSource by remember { mutableStateOf<DragSource?>(null) }
        val density = LocalDensity.current
        // TD-52 Ф2d-hover: индекс слота под курсором при drag.
        var hoverSlot by remember { mutableStateOf<Int?>(null) }
        // TD-52 Ф2c: логика клика по слоту.
        // - Если выбран модуль в inventory: пытаемся install.
        // - Иначе, если слот занят: uninstall.
        // - Иначе: toggle выделения слота.
        val handleSlotClick: (Int) -> Unit = { index ->
            val slot = ship.slots.firstOrNull { it.index == index }
            if (slot != null) {
                // Корпус в центре — не модуль. Одиночный клик его НЕ снимает:
                // случайное нажатие на центр сетки не должно раздевать корабль.
                // Снятие — только двойным кликом (см. onSlotDoubleClick).
                if (slot.type == org.oncraft.entity.model.SlotType.HULL) {
                    selectedSlot = null
                } else if (slot.locked && slot.unlockCost != null) {
                    // TD-52 Ф3: locked slot → unlock attempt.
                    onUnlock(slot.index)
                } else if (selectedModule != null) {
                    val modInstanceId = selectedModule!!
                    val moduleBp = inventory?.find(modInstanceId)?.templateId?.let { modules[it] }
                    when {
                        // Модуль уже ушёл из инвентаря (например, только что установлен
                        // drag-ом, а UI ещё не перерисовался). Молча сбрасываем выбор,
                        // иначе следующий клик будет пытаться поставить несуществующий item.
                        moduleBp == null -> selectedModule = null
                        moduleBp.type != slot.type -> selectedModule = null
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
                    // Одиночный клик по занятому слоту открывает панель энергии.
                    // Снятие модуля — только двойным кликом (случайное снятие
                    // при настройке энергии было бы слишком дорогой ошибкой).
                    selectedSlot = if (selectedSlot == index) null else index
                } else {
                    selectedSlot = if (selectedSlot == index) null else index
                }
            }
        }
        // Двойной клик по гексу — единственный способ снять модуль.
        val onSlotDoubleClick: (Int) -> Unit = { index ->
            val slot = ship.slots.firstOrNull { it.index == index }
            if (slot != null && !slot.locked) {
                // Корпус снимается только двойным кликом: одиночный слишком
                // легко нажать случайно, а надетый корпус — основа всего.
                if (slot.type == org.oncraft.entity.model.SlotType.HULL) {
                    if (canChangeHull) onRemoveHull()
                    selectedSlot = null
                } else if (!slot.isEmpty) {
                    onUninstall(index)
                    selectedSlot = null
                }
            }
        }
        // TD-52 Ф2d-hover: hit-test слота по позиции курсора.
        // Переиспользуется в onDrag (hover) и onDragEnd (drop).
        val computeSlotAt: (Offset) -> Int? = { pos ->
            val cb = canvasBounds
            val sb = screenBounds
            // TD-52 Ф2d-ext: резолв типа модуля из источника drag.
            val src = dragSource
            val draggedTemplateId: String? = when (src) {
                is DragSource.FromInventory -> inventory?.find(src.instanceId)?.templateId
                is DragSource.FromSlot -> ship.slots.firstOrNull { it.index == src.slotIndex }?.moduleId
                null -> null
            }
            // TD-22 Ф3a: корпуса нет в `modules` — без отдельной ветки drop
            // на HULL-гекс не срабатывает вовсе (computeSlotAt вернёт null).
            val isHullDrag = draggedTemplateId != null &&
                draggedTemplateId.startsWith(org.oncraft.item.model.ItemInstance.HULL_PREFIX)
            val draggedBp = if (isHullDrag) null else draggedTemplateId?.let { modules[it] }
            // Источник — слот: не подсвечивать сам слот.
            val sourceSlotIndex = (src as? DragSource.FromSlot)?.slotIndex
            // Корпус тоже валидный источник drag — hit-test нужен и для него.
            if (cb != null && sb != null && (draggedBp != null || isHullDrag)) {
                val canvasCx = (cb.left - sb.left) + cb.width / 2f
                val canvasCy = (cb.top - sb.top) + cb.height / 2f
                val d = density.density
                val canvasWidthDp = cb.width / d
                val canvasHeightDp = cb.height / d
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
                ship.slots.firstOrNull { slot ->
                    !slot.locked &&
                        slot.index != sourceSlotIndex &&
                        // Корпус: HULL-слот принимает только корпус.
                        (if (isHullDrag) {
                            slot.type == org.oncraft.entity.model.SlotType.HULL
                        } else {
                            slot.type == draggedBp?.type
                        }) &&
                        run {
                            val r = hexRadiusPx * slot.size
                            val (dx, dy) = HexGeometry.axialToPixel(slot.x, slot.y, r)
                            val slotCx = canvasCx + dx
                            val slotCy = canvasCy + dy
                            val distX = pos.x - slotCx
                            val distY = pos.y - slotCy
                            distX * distX + distY * distY < r * r
                        }
                }?.index
            } else null
        }
        // TD-52 Ф2d-ext: drag из слота.
        val onSlotDragStart: (Int, Offset) -> Unit = { slotIndex, offset ->
            val slotTopLeft = slotRootPositions[slotIndex] ?: Offset.Zero
            val screenTopLeft = screenBounds?.topLeft ?: Offset.Zero
            dragSource = DragSource.FromSlot(slotIndex)
            dragPosition = slotTopLeft - screenTopLeft + offset
            hoverSlot = null
        }
        val onSlotDrag: (Offset) -> Unit = { dragAmount ->
            dragPosition += dragAmount
            hoverSlot = computeSlotAt(dragPosition)
            // TD-52-ext-fix: подсветка панели при наведении.
            val pb = panelBounds
            val sb = screenBounds
            panelHighlighted = pb != null && sb != null && run {
                val localPanel = Rect(
                    left = pb.left - sb.left,
                    top = pb.top - sb.top,
                    right = pb.right - sb.left,
                    bottom = pb.bottom - sb.top,
                )
                localPanel.contains(dragPosition)
            }
        }
        // TD-52 Ф2d-ext: общая логика drop — вызывается из onDragEnd inventory
        // и из onSlotDragEnd. НЕ сбрасывает state — только выполняет действие.
        val performDrop: () -> Unit = {
            val src = dragSource
            val hitIndex = computeSlotAt(dragPosition)
            when (src) {
                is DragSource.FromInventory -> {
                    if (hitIndex != null) {
                        val hitSlot = ship.slots.firstOrNull { it.index == hitIndex }
                        if (hitSlot != null && !hitSlot.locked) {
                            val moduleBp = inventory?.find(src.instanceId)?.templateId?.let { modules[it] }
                            if (moduleBp != null && moduleBp.type == hitSlot.type) {
                                if (hitSlot.isEmpty) {
                                    onInstall(hitSlot.index, src.instanceId)
                                } else {
                                    onSwap(hitSlot.index, src.instanceId)
                                }
                            }
                        }
                    }
                }
                is DragSource.FromSlot -> {
                    val pb = panelBounds
                    val sb = screenBounds
                    // TD-52-ext-fix: dragPosition в ShipScreen-локальных координатах,
                    // panelBounds в root. Компенсация как в computeSlotAt.
                    val isOverPanel = pb != null && sb != null && run {
                        val localPanel = Rect(
                            left = pb.left - sb.left,
                            top = pb.top - sb.top,
                            right = pb.right - sb.left,
                            bottom = pb.bottom - sb.top,
                        )
                        localPanel.contains(dragPosition)
                    }
                    when {
                        isOverPanel -> {
                            // HULL — это сам корпус, а не модуль. Перетаскивание
                            // в трюм должно идти через removeHull: иначе
                            // снимается moduleId из слота, а ship.hullId остаётся,
                            // и корпус дублируется (баг из игры).
                            val draggedSlot = ship.slots.firstOrNull { it.index == src.slotIndex }
                            if (draggedSlot?.type == org.oncraft.entity.model.SlotType.HULL) {
                                if (canChangeHull) onRemoveHull()
                            } else {
                                onUninstall(src.slotIndex)
                            }
                        }
                        hitIndex != null && hitIndex != src.slotIndex -> {
                            val fromSlot = ship.slots.firstOrNull { it.index == src.slotIndex }
                            val toSlot = ship.slots.firstOrNull { it.index == hitIndex }
                            if (fromSlot != null && toSlot != null) {
                                val fromBp = fromSlot.moduleId?.let { modules[it] }
                                val toBp = toSlot.moduleId?.let { modules[it] }
                                if (fromBp != null) {
                                    if (toSlot.isEmpty) {
                                        if (toSlot.type == fromSlot.type) {
                                            onMoveModule(src.slotIndex, hitIndex)
                                        }
                                    } else if (toBp != null && toBp.type == fromBp.type) {
                                        onMoveModule(src.slotIndex, hitIndex)
                                    }
                                }
                            }
                        }
                        else -> { /* no-op: мимо */ }
                    }
                }
                null -> { /* no-op */ }
            }
        }
        val onSlotDragEnd: () -> Unit = {
            performDrop()
            dragSource = null
            dragPosition = Offset.Zero
            hoverSlot = null
            panelHighlighted = false
        }
        val onSlotDragCancel: () -> Unit = {
            dragSource = null
            dragPosition = Offset.Zero
            hoverSlot = null
            panelHighlighted = false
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
                if (!readOnly) {
                SoundButton(onClick = onBack) {
                    Text("\u2190 Назад")
                }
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
                StatRow("Щит", "${ship.stats["shieldReduction"] ?: 0} %")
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
                    hoverSlot = hoverSlot,
            onSlotClick = handleSlotClick,
            onSlotDoubleClick = onSlotDoubleClick,
            instanceDurability = instanceDurability,
                    onSlotBounds = { idx, topLeft -> slotRootPositions[idx] = topLeft },
                    onSlotDragStart = onSlotDragStart,
                    onSlotDrag = onSlotDrag,
                    onSlotDragEnd = onSlotDragEnd,
                    onSlotDragCancel = onSlotDragCancel,
                    readOnly = readOnly,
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
            if (!readOnly) {
            Column(
                modifier = Modifier
                    .width(320.dp)
                    .fillMaxHeight()
                    .background(
                        if (panelHighlighted) Color(0x6642A5F5) else Color(0xFF0F172A)
                    )
                    .onGloballyPositioned { coords ->
                        panelBounds = coords.boundsInRoot()
                    }
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                val items = (inventory ?: org.oncraft.inventory.model.Inventory.EMPTY).all()
                // Бюджет реактора всегда на виду: игрок должен видеть, что трат
                // больше, чем даёт реактор, ещё до открытия панели модуля.
                if (energyCapacity > 0) {
                    val over = energyDemand > energyCapacity
                    Text(
                        text = "Энергия: " +
                            org.oncraft.app.ship.LoadoutRules.formatEnergy(energyDemand) + " / " +
                            org.oncraft.app.ship.LoadoutRules.formatEnergy(energyCapacity) +
                            if (over) "  — перегруз" else "",
                        color = if (over) EnergyColors.Broken else EnergyColors.TextMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(8.dp))
                }
                // Панель энергии выбранного гекса. Открывается одиночным кликом
                // по занятому слоту; снятие модуля — только двойным кликом.
                val energySlot = selectedSlot?.let { idx ->
                    ship.slots.firstOrNull { it.index == idx && !it.isEmpty }
                }
                if (energySlot != null && energySlot.type != org.oncraft.entity.model.SlotType.HULL) {
                    val energyModule = energySlot.moduleId?.let { modules[it] }
                    if (energyModule != null) {
                        // Шаг + разрешён, если после него суммарный спрос
                        // не превысит реактор. Считаем прирост точно, а не
                        // «есть ли запас»: шаг 10% от дешёвого модуля может не
                        // увеличить спрос вообще.
                        val moduleCost = energyModule.energyCost
                        val before = moduleCost * energySlot.energyAllocation *
                            org.oncraft.entity.model.Slot.ENERGY_SCALE / 100
                        val next = (energySlot.energyAllocation + Slot.ALLOCATION_STEP)
                            .coerceAtMost(Slot.MAX_ALLOCATION)
                        val after = moduleCost * next *
                            org.oncraft.entity.model.Slot.ENERGY_SCALE / 100
                        val canRaiseNow = energySlot.enabled &&
                            energySlot.energyAllocation < Slot.MAX_ALLOCATION &&
                            (energyDemand - before + after) <= energyCapacity
                        ModuleEnergyPanel(
                            slot = energySlot,
                            module = energyModule,
                            broken = org.oncraft.app.ship.LoadoutRules.isSlotBroken(
                                energySlot, instanceDurability,
                            ),
                            capacity = energyCapacity,
                            demand = energyDemand,
                            canRaise = canRaiseNow,
                            moduleDurabilityText = run {
                                val instId = energySlot.moduleInstanceId
                                val cur = instId?.let { instanceDurability?.invoke(it) }
                                val max = energyModule.maxDurability
                                if (cur == null) "—" else "$cur / $max"
                            },
                            onSetAllocation = { v -> onSetAllocation(energySlot.index, v) },
                            onToggle = { on -> onToggleModule(energySlot.index, on) },
                            onClose = { selectedSlot = null },
                        )
                    }
                }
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
                                    .pointerInput(item.id, readOnly, ship.slots) {
                                        if (readOnly) return@pointerInput
                                        detectTapGestures(
                                            onTap = {
                                                selectedModule = if (isSelected) null else item.id
                                            },
                                            onDoubleTap = {
                                                // Двойной клик — авто-установка в первый подходящий
                                                // пустой слот; если такого нет — замена в занятом.
                                                //
                                                // ВАЖНО: onTap в detectTapGestures вызывается только
                                                // после того, как двойной тап НЕ состоялся — поэтому
                                                // он не может «съесть» первый клик двойного.
                                                val bp = modules[item.templateId]
                                                if (bp != null) {
                                                    val free = ship.slots.firstOrNull {
                                                        !it.locked && it.isEmpty && it.type == bp.type
                                                    }
                                                    if (free != null) {
                                                        onInstall(free.index, item.id)
                                                        selectedModule = null
                                                        selectedSlot = null
                                                    } else {
                                                        val occupied = ship.slots.firstOrNull {
                                                            !it.locked && !it.isEmpty && it.type == bp.type
                                                        }
                                                        if (occupied != null) {
                                                            onSwap(occupied.index, item.id)
                                                            selectedModule = null
                                                            selectedSlot = null
                                                        } else {
                                                            // Нет ни свободного, ни заменяемого слота —
                                                            // подсвечиваем модуль, чтобы было видно, что клик дошёл.
                                                            selectedModule = item.id
                                                        }
                                                    }
                                                }
                                            },
                                        )
                                    }
                                    .pointerInput(item.id, readOnly, ship.slots) {
                                        if (readOnly) return@pointerInput
                                        detectDragGestures(
                                            onDragStart = { offset ->
                                                val itemTopLeft = itemRootPositions[item.id] ?: Offset.Zero
                                                val screenTopLeft = screenBounds?.topLeft ?: Offset.Zero
                                                dragSource = DragSource.FromInventory(item.id)
                                                // Компенсация: boundsInRoot относительно всего окна, ghost
                                                // рисуется в ShipScreen Box → вычитаем верхнюю границу.
                                                dragPosition = itemTopLeft - screenTopLeft + offset
                                                hoverSlot = null
                                                // Сброс click-выбора: иначе после drag остаётся
                                                // «выбранный» модуль, и следующий клик по слоту
                                                // делает swap вместо install (баг click-after-drag).
                                                selectedModule = null
                                                selectedSlot = null
                                            },
                                            onDragEnd = {
                                                performDrop()
                                                dragSource = null
                                                dragPosition = Offset.Zero
                                                hoverSlot = null
                                                panelHighlighted = false
                                                // Drop уже применён — не оставляем ничего выбранным.
                                                selectedModule = null
                                                selectedSlot = null
                                            },
                                            onDragCancel = {
                                                dragSource = null
                                                dragPosition = Offset.Zero
                                                hoverSlot = null
                                                panelHighlighted = false
                                                selectedModule = null
                                                selectedSlot = null
                                            },
                                        ) { change, dragAmount ->
                                            change.consume()
                                            dragPosition += dragAmount
                                            // TD-52 Ф2d-hover: обновляем подсветку target-слота.
                                            hoverSlot = computeSlotAt(dragPosition)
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
                            // TD-211: корпус в трюме — кликабельная строка.
                            // Раньше он попадал сюда как «мусор» без обработчика,
                            // и надеть купленный корпус было физически нечем:
                            // снял старый — и остался без корабля.
                            val isHullItem = item.templateId.startsWith(
                                org.oncraft.item.model.ItemInstance.HULL_PREFIX
                            )
                            Text(
                                (if (isHullItem && canChangeHull) "\u25C6 " else "\u25CF ") +
                                    "$displayName$countSuffix",
                                color = if (isHullItem && canChangeHull) Color(0xFFFFB74D)
                                else Color(0xFFB0BEC5),
                                fontSize = 13.sp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .then(
                                        if (isHullItem && canChangeHull && !readOnly) {
                                            Modifier.clickable { onInstallHull(item.id) }
                                        } else Modifier
                                    )
                                    .padding(vertical = 2.dp),
                            )
                        }
                    }
                }
            }
            }
        }

        // TD-52 Ф2d-ext: ghost рендерится для обоих источников (inventory + slot).
        val ghostName: String? = when (val src = dragSource) {
            is DragSource.FromInventory -> {
                inventory?.find(src.instanceId)?.templateId?.let { tid ->
                    modules[tid]?.name ?: tid
                }
            }
            is DragSource.FromSlot -> {
                ship.slots.firstOrNull { it.index == src.slotIndex }?.moduleId?.let { tid ->
                    modules[tid]?.name ?: tid
                }
            }
            null -> null
        }
        if (ghostName != null) {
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
    hoverSlot: Int? = null,
    onSlotClick: (Int) -> Unit,
    /** Двойной клик по занятому гексу — снять модуль. */
    onSlotDoubleClick: (Int) -> Unit = {},
    /** Прочность модуля по инстансу (для красного гекса сломанного модуля). */
    instanceDurability: ((String) -> Int?)? = null,
    onSlotBounds: (slotIndex: Int, topLeftRoot: Offset) -> Unit = { _, _ -> },
    onSlotDragStart: (slotIndex: Int, offset: Offset) -> Unit = { _, _ -> },
    onSlotDrag: (dragAmount: Offset) -> Unit = {},
    onSlotDragEnd: () -> Unit = {},
    onSlotDragCancel: () -> Unit = {},
    readOnly: Boolean = false,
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
        // Квантование по 4dp — ключ к отсутствию мерцания: `widthDp`/`heightDp`
        // приходят из BoxWithConstraints и меняются на доли пикселя между
        // кадрами. Любой зависящий от них размер текста (а через него —
        // textMeasurer.measure) пересобирал layout на каждом кадре.
        val hexRadiusDp = (minOf(
            widthDp / (2f * xUnits),
            heightDp / (2f * yUnits),
        ).coerceAtMost(80f) / 4f).toInt() * 4f

        val textMeasurer = rememberTextMeasurer()

        // Слой 1: рисование
        Canvas(
            Modifier.fillMaxSize()
        ) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val hexRadiusPx = hexRadiusDp.dp.toPx()

            // Габарит корпуса — пропорционален гексу.
            val bodyHalf = hexRadiusPx * 0.7f

            // Корпус: 3D-голограмма корабля из слотов.
            //
            // Раньше здесь был квадрат-плейсхолдер: он ничего не говорил
            // о том, что надето. Теперь корпус собирается из тех же
            // слотов, что и сетка вокруг, а сломанный модуль просто
            // не добавляет геометрии — отрыв виден сразу.
            val hullModel = org.oncraft.ui.desktop.theme.shipWithModules(
                hull = org.oncraft.ui.desktop.theme.wireModel(
                    org.oncraft.entity.model.SlotType.HULL,
                    tier = 1,
                    detail = org.oncraft.ui.desktop.theme.detailForIconSize(hexRadiusDp * 4f),
                ),
                modules = org.oncraft.ui.desktop.theme.ShipModelBridge.modulesOf(
                    ship,
                    durabilityOf = instanceDurability,
                ),
                detail = org.oncraft.ui.desktop.theme.detailForIconSize(hexRadiusDp * 4f),
            )
            val bodyFrame = org.oncraft.ui.desktop.theme.buildFrame(
                model = hullModel,
                size = bodyHalf * 2f,
                inset = 0.05f,
                angleRad = 0.6f,
            )
            // Проекция `buildFrame` центрирована в (0,0), а канвас — нет.
            drawContext.canvas.save()
            drawContext.canvas.translate(cx - bodyHalf, cy - bodyHalf)
            bodyFrame.faces.forEach { face ->
                val points = face.points
                val shade = face.normal.z
                val path = Path().apply {
                    moveTo(points.first().x, points.first().y)
                    for (i in 1 until points.size) lineTo(points[i].x, points[i].y)
                    close()
                }
                drawPath(
                    path = path,
                    color = Color(0xFF3FD8FF).copy(alpha = 0.10f + shade * 0.15f),
                )
            }
            bodyFrame.edges.forEach { (a, b) ->
                drawLine(Color(0xFF3FD8FF).copy(alpha = 0.55f), a, b, strokeWidth = 1f)
            }
            drawContext.canvas.restore()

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
                val isSelected = slot.index == selectedSlot
                val isHover = slot.index == hoverSlot
                val isHullSlot = slot.type == org.oncraft.entity.model.SlotType.HULL
                val fill = when {
                    isHover -> Color(0xFF42A5F5).copy(alpha = 0.25f)  // голубой — полупрозрачный
                    isHullSlot -> Color(0xFF3A2A1F).copy(alpha = 0.5f) // корпус — тёплый, полупрозрачный
                    slot.locked -> Color(0xFF1A1F26).copy(alpha = 0.6f)
                    slot.isEmpty -> Color(0xFF0F172A).copy(alpha = 0.5f)
                    else -> Color(0xFF1F3A2E).copy(alpha = 0.4f) // занятый слот — полупрозрачный
                }
                val stroke = when {
                    isSelected -> Color(0xFFFFC107)
                    isHullSlot -> Color(0xFFFFB74D)
                    slot.locked -> Color(0xFF37474F)
                    slot.isEmpty -> Color(0xFF546E7A)
                    // Состояние энергии: синий недокорм, оранжевый форсаж,
                    // тусклый выключен, красный сломан (решение 2026-10-21).
                    else -> slotAccent(
                        slot,
                        broken = org.oncraft.app.ship.LoadoutRules.isSlotBroken(slot, instanceDurability),
                    )
                }
                drawPath(path, color = fill)
                drawPath(path, color = stroke, style = Stroke(width = if (isSelected) 3f else 2f))

                // TD-22-debug: текстовый label модуля в гексе.
                val mid = slot.moduleId
                if (mid != null) {
                    val abbr = when {
                        mid.startsWith("shield_special") -> "ABL"
                        mid.startsWith("shield")         -> "SHD"
                        mid.startsWith("laser")          -> "LAS"
                        mid.startsWith("missile")        -> "MSL"
                        mid.startsWith("engine")         -> "ENG"
                        mid.startsWith("fuel")           -> "FUEL"
                        mid.startsWith("hull")           -> "HUL"
                        mid.startsWith("scanner")        -> "SCN"
                        mid.startsWith("locator")        -> "LOC"
                        mid.startsWith("repair")         -> "DRN"
                        mid.startsWith("cargo")          -> "GRB"
                        mid.startsWith("reactor")        -> "REA"
                        else -> mid.take(4).uppercase()
                    }
                    val tier = mid.substringAfterLast("_mk", "")
                    val label = abbr + tier
                    // Антимерцание: размер шрифта округляется до целого dp, а не
                    // квантуется по 2dp. Шаг 2 давал «прыжки» между двумя
                    // размерами при дрожании hexRadiusDp на границе — текст
                    // мигал. Целый dp убирает этот порог.
                    val textDp = (hexRadiusDp * 0.32f).toInt().coerceAtLeast(8)
                    val style = TextStyle(
                        color = Color.White,
                        fontSize = textDp.sp,
                        fontWeight = FontWeight.Bold
                    )
                    // Кеш измерений: без него textMeasurer.measure пересобирает
                    // layout на каждом кадре (мерцание в новой механике энергии).
                    val measured = textMeasurer.measure(label, style)
                    
                    // Тёмная подложка под текст — чтобы читался на любом фоне гекса.
                    val pad = 2f.dp.toPx()
                    drawRect(
                        color = Color.Black.copy(alpha = 0.55f),
                        topLeft = Offset(
                            hx - measured.size.width / 2f - pad,
                            hy - measured.size.height / 2f - pad
                        ),
                        size = androidx.compose.ui.geometry.Size(
                            measured.size.width + pad * 2f,
                            measured.size.height + pad * 2f
                        ),
                    )
                    
                    drawText(
                        textLayoutResult = measured,
                        topLeft = Offset(
                            hx - measured.size.width / 2f,
                            hy - measured.size.height / 2f
                        )
                    )

                    // Индикатор энергии под названием модуля (решение 2026-10-21).
                    // Раньше `EnergyBar` существовал, но не вызывался — игрок не видел
                    // состояния питания вообще. Теперь оно видно прямо в гексе:
                    // «100» норма, «50» недокорм, «200» форсаж, «—» выключен, «X» сломан.
                    if (slot.type != org.oncraft.entity.model.SlotType.HULL &&
                        slot.type != org.oncraft.entity.model.SlotType.REACTOR
                    ) {
                        val broken = org.oncraft.app.ship.LoadoutRules.isSlotBroken(
                            slot, instanceDurability,
                        )
                        val marker = when {
                            broken -> "X"
                            !slot.enabled -> "--"
                            slot.energyAllocation == 0 -> "0"
                            slot.energyAllocation != 100 -> "${slot.energyAllocation}"
                            else -> null
                        }
                        if (marker != null) {
                            val markStyle = TextStyle(
                                color = slotAccent(slot, broken),
                                fontSize = (textDp * 0.7f).coerceAtLeast(7f).sp,
                                fontWeight = FontWeight.Bold,
                            )
                            val mark = textMeasurer.measure(marker, markStyle)
                            drawText(
                                textLayoutResult = mark,
                                topLeft = Offset(
                                    hx - mark.size.width / 2f,
                                    hy + measured.size.height / 2f - 2f,
                                ),
                            )
                        }
                    }
                }
            }
        }

        // Слой 2: клики + drag-источник
        ship.slots.forEach { slot ->
            val r = hexRadiusDp * slot.size
            val (dx, dy) = HexGeometry.axialToPixel(slot.x, slot.y, r)
            Box(
                modifier = Modifier
                    .offset(x = dx.dp, y = dy.dp)
                    .size((r * 2f).dp)
                    // TD-211: гекс — единственный носитель жестов (tap + drag).
                    // Публикуем его в семантике, иначе UI-тест не может
                    // ни найти слот, ни кликнуть по нему: подписи рисуются
                    // через drawText в Canvas и для семантики невидимы.
                    .semantics {
                        // Важно присваивать через `this.` — иначе читается
                        // геттер свойства, и Compose падает с UnsupportedOperationException.
                        this.contentDescription = "slot:${slot.index}:" +
                            (slot.moduleId ?: slot.type.name) +
                            if (slot.type == org.oncraft.entity.model.SlotType.HULL) ":hull" else ""
                    }
                    .onGloballyPositioned { coords ->
                        onSlotBounds(slot.index, coords.boundsInRoot().topLeft)
                    }
                    // ВАЖНО: clickable + detectDragGestures на одном элементе конфликтуют —
                    // после перетаскивания clickable тоже срабатывает и делает лишний
                    // uninstall/install (баг click-after-drag). Один pointerInput решает оба жеста.
                    .pointerInput(slot.index, slot.moduleId, slot.moduleInstanceId, slot.locked, readOnly) {
                        if (readOnly) return@pointerInput
                        detectTapGestures(
                            onTap = { onSlotClick(slot.index) },
                            onDoubleTap = {
                                // Двойной клик — снять модуль или корпус.
                                // Единственный путь к снятию: одиночный клик
                                // открывает панель энергии, чтобы настройка
                                // питания не теряла модули случайно.
                                // HULL не исключаем: корпус тоже снимается
                                // двойным кликом (как и требует владелец).
                                if (!slot.locked && !slot.isEmpty) {
                                    onSlotDoubleClick(slot.index)
                                }
                            },
                        )
                    }
                    .pointerInput(slot.index, slot.moduleId, slot.moduleInstanceId, slot.locked, readOnly) {
                        if (readOnly) return@pointerInput
                        detectDragGestures(
                            onDragStart = { offset ->
                                // TD-52 Ф2d-ext: drag из слота возможен только
                                // для занятого и незаблокированного слота.
                                if (!slot.locked && !slot.isEmpty) {
                                    onSlotDragStart(slot.index, offset)
                                }
                            },
                            onDragEnd = { onSlotDragEnd() },
                            onDragCancel = { onSlotDragCancel() },
                        ) { change, dragAmount ->
                            change.consume()
                            onSlotDrag(dragAmount)
                        }
                    },
            )
        }
    }
}
