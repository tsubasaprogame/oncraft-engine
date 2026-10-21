package org.oncraft.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.inventory.model.Inventory
import org.oncraft.ship.model.ShipInstance

/**
 * Экран обмена между инвентарём корабля и инвентарём локации.
 *
 * Решение 2026-10-21: у каждой локации (станция/планета/луна) свой **бесконечный**
 * инвентарь. Игрок перетаскивает модули в обе стороны: свой ↔ локация.
 * Раздельные инвентари выбраны специально — один общий склад давал бы
 * конфликты владения стаком.
 *
 * Экран **не содержит бизнес-логики**: он только показывает два списка
 * и зовёт [onTakeToShip] / [onMoveToLocation]. Правила (место на корабле,
 * наличие предмета, стеки) живут в `LoadoutRules` на доменном слое.
 */
@Composable
fun LocationStorageScreen(
    locationName: String,
    ship: ShipInstance,
    shipInventory: Inventory,
    locationInventory: Inventory,
    onTakeToShip: (instanceId: String) -> Unit = {},
    onMoveToLocation: (instanceId: String) -> Unit = {},
    onBack: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val shipUsed = shipInventory.all().sumOf { it.count }
    val shipCapacity = if (ship.hasHull) ship.cargoCapacity else 0
    val roomLeft = (shipCapacity - shipUsed).coerceAtLeast(0)
    val canTransfer = ship.hasHull && roomLeft > 0

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF0B1020)),
    ) {
        Column(Modifier.fillMaxSize().padding(20.dp)) {
            Text(
                text = "Склад: $locationName",
                color = Color(0xFFE0E0E0),
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = if (ship.hasHull) {
                    "Трюм корабля: $shipUsed / $shipCapacity (свободно $roomLeft)"
                } else {
                    "Без корпуса трюм недоступен — сначала поставьте корпус"
                },
                color = if (ship.hasHull) Color(0xFF90A4AE) else Color(0xFFFF8A65),
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(16.dp))

            Row(Modifier.fillMaxSize()) {
                InventoryColumn(
                    title = "Корабль",
                    items = shipInventory.all().map {
                        InventoryRow(it.id, it.templateId, it.count)
                    },
                    actionLabel = "→ на склад",
                    actionEnabled = { locationInventory.isNotEmpty },
                    onAction = onMoveToLocation,
                    modifier = Modifier.weight(1f).fillMaxSize(),
                )
                Spacer(Modifier.width(16.dp))
                InventoryColumn(
                    title = locationName,
                    items = locationInventory.all().map {
                        InventoryRow(it.id, it.templateId, it.count)
                    },
                    actionLabel = "→ на корабль",
                    actionEnabled = { canTransfer },
                    onAction = onTakeToShip,
                    modifier = Modifier.weight(1f).fillMaxSize(),
                )
            }

            Spacer(Modifier.height(12.dp))
            Text(
                text = "← Назад",
                color = Color(0xFF80CBC4),
                fontSize = 14.sp,
                modifier = Modifier
                    .clickable { onBack() }
                    .padding(vertical = 6.dp),
            )
        }
    }
}

/** Плоская строка инвентаря — id, шаблон, количество. */
data class InventoryRow(
    val instanceId: String,
    val templateId: String,
    val count: Int,
)

@Composable
private fun InventoryColumn(
    title: String,
    items: List<InventoryRow>,
    actionLabel: String,
    actionEnabled: () -> Boolean,
    onAction: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedId by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = modifier
            .background(Color(0xFF131A2E), RoundedCornerShape(6.dp))
            .border(1.dp, Color(0xFF263238), RoundedCornerShape(6.dp))
            .padding(12.dp),
    ) {
        Text(title, color = Color(0xFFB0BEC5), fontSize = 15.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))

        if (items.isEmpty()) {
            Text("Пусто", color = Color(0xFF607D8B), fontSize = 12.sp)
        } else {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                items.forEach { row ->
                    val selected = selectedId == row.instanceId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectedId = if (selected) null else row.instanceId }
                            .background(if (selected) Color(0xFF1E3A4F) else Color.Transparent)
                            .padding(vertical = 4.dp, horizontal = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(row.templateId, color = Color(0xFFCFD8DC), fontSize = 13.sp)
                        Text("x${row.count}", color = Color(0xFF90A4AE), fontSize = 13.sp)
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            val enabled = selectedId != null && actionEnabled()
            Text(
                text = actionLabel,
                color = if (enabled) Color(0xFF80CBC4) else Color(0xFF455A64),
                fontSize = 13.sp,
                modifier = Modifier
                    .clickable(enabled = enabled) {
                        selectedId?.let { id ->
                            onAction(id)
                            selectedId = null
                        }
                    }
                    .padding(vertical = 6.dp),
            )
        }
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {}
    }
}
