package org.oncraft.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.blueprint.model.ModuleBlueprint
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
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize().background(Color(0xFF0B1020))) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp)
                .verticalScroll(rememberScrollState()),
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

            // Слоты
            Text("Слоты (${ship.slots.size})", color = Color(0xFFB0BEC5), fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            if (ship.slots.isEmpty()) {
                Text("Слотов нет", color = Color(0xFF78909C), fontSize = 13.sp)
            } else {
                ship.slots.forEach { slot ->
                    SlotRow(slot = slot, modules = modules)
                    Spacer(Modifier.height(4.dp))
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

@Composable
private fun SlotRow(slot: Slot, modules: Map<String, ModuleBlueprint>) {
    val moduleName = slot.moduleId?.let { modules[it]?.name } ?: "—"
    val slotType = slot.type.name
    val status = when {
        slot.locked -> "🔒"
        slot.isEmpty -> "○"
        else -> "●"
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(status, fontSize = 14.sp)
        Text("[$slotType]", color = Color(0xFF64B5F6), fontSize = 13.sp)
        Text(moduleName, color = Color(0xFFE0E0E0), fontSize = 13.sp)
    }
}
