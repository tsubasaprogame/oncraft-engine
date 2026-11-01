package org.oncraft.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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

// Панель энергии выбранного модуля. Показывает последствия ДО действия:
// эффективность, износ и остаток бюджета пересчитаны сразу при смене процента.

@Composable
internal fun ModuleEnergyPanel(
    slot: Slot,
    module: ModuleBlueprint,
    broken: Boolean,
    capacity: Int,
    demand: Int,
    canRaise: Boolean,
    /** Прочность модуля в формате «текущая/макс» или «—», если не отслеживается. */
    moduleDurabilityText: String = "—",
    onSetAllocation: (Int) -> Unit,
    onToggle: (Boolean) -> Unit,
    onClose: () -> Unit,
) {
    val accent = slotAccent(slot, broken)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 16.dp)
            .background(EnergyColors.PanelBg, RoundedCornerShape(10.dp))
            .border(1.dp, accent, RoundedCornerShape(10.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                module.name,
                color = EnergyColors.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Text(
                "X",
                color = EnergyColors.TextMuted,
                fontSize = 13.sp,
                modifier = Modifier.padding(start = 8.dp).clickable { onClose() },
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            StepButton("-", enabled = slot.enabled && slot.energyAllocation > 0) {
                onSetAllocation(slot.energyAllocation - Slot.ALLOCATION_STEP)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (!slot.enabled) "OFF" else "${slot.energyAllocation}%",
                    color = accent,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(4.dp))
                EnergyBar(slot = slot, broken = broken)
            }
            Spacer(Modifier.width(10.dp))
            StepButton(
                label = "+",
                enabled = slot.enabled && canRaise && slot.energyAllocation < Slot.MAX_ALLOCATION,
            ) {
                onSetAllocation(slot.energyAllocation + Slot.ALLOCATION_STEP)
            }
        }

        ConsequenceLine(slot = slot, broken = broken)

        // Прочность модуля: HP модуля рядом с бюджетом реактора (запрос владельца).
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("HP модуля", color = EnergyColors.TextMuted, fontSize = 11.sp)
            Text(
                text = moduleDurabilityText,
                color = if (broken) EnergyColors.Broken else EnergyColors.TextPrimary,
                fontSize = 11.sp,
            )
        }

        Text(
            text = if (demand > capacity) {
                "Перегруз: " + org.oncraft.app.ship.LoadoutRules.formatEnergy(demand) +
                    " / " + org.oncraft.app.ship.LoadoutRules.formatEnergy(capacity) +
                    " — снизьте энергию другого модуля"
            } else {
                "Бюджет реактора: " + org.oncraft.app.ship.LoadoutRules.formatEnergy(demand) +
                    " / " + org.oncraft.app.ship.LoadoutRules.formatEnergy(capacity)
            },
            color = if (demand > capacity) EnergyColors.Broken else EnergyColors.TextMuted,
            fontSize = 11.sp,
        )
        Text(
            "Двойной клик по гексу — снять модуль",
            color = EnergyColors.TextDim,
            fontSize = 10.sp,
        )
        Spacer(Modifier.height(2.dp))
        BannerButton(
            label = if (slot.enabled) "Выключить модуль" else "Включить модуль",
            accent = if (slot.enabled) EnergyColors.Disabled else Color(0xFF22C55E),
        ) { onToggle(!slot.enabled) }
    }
}
