package org.oncraft.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.blueprint.model.ModuleBlueprint
import org.oncraft.entity.model.Slot
import org.oncraft.entity.model.SlotType

// Панель энергии модуля (решение 2026-10-21). Логика в LoadoutRules,
// здесь только отображение последствий и передача намерения наверх.
// Цвета: нейтраль 100%, синий недокорм, оранжевый форсаж, красный сломан.

internal object EnergyColors {
    val Nominal = Color(0xFF64748B)
    val Underpower = Color(0xFF38BDF8)
    val Overdrive = Color(0xFFF59E0B)
    val Disabled = Color(0xFF334155)
    val Broken = Color(0xFFEF4444)
    val Track = Color(0xFF1E293B)
    val PanelBg = Color(0xFF111C33)
    val TextPrimary = Color(0xFFE2E8F0)
    val TextMuted = Color(0xFF94A3B8)
    val TextDim = Color(0xFF64748B)
}

internal fun slotAccent(slot: Slot, broken: Boolean): Color = when {
    broken -> EnergyColors.Broken
    !slot.isOperating -> EnergyColors.Disabled
    slot.isOverdriven -> EnergyColors.Overdrive
    slot.isUnderpowered -> EnergyColors.Underpower
    else -> EnergyColors.Nominal
}

@Composable
internal fun EnergyBar(slot: Slot, broken: Boolean, modifier: Modifier = Modifier) {
    if (slot.isEmpty || slot.type == SlotType.HULL) return
    val fill = if (!slot.isOperating) 0f else (slot.energyAllocation / 200f).coerceIn(0f, 1f)
    Box(modifier.height(3.dp).fillMaxWidth().clip(RoundedCornerShape(2.dp))
        .background(EnergyColors.Track)) {
        Box(Modifier.fillMaxWidth(fill).height(3.dp)
            .clip(RoundedCornerShape(2.dp)).background(slotAccent(slot, broken)))
    }
}
