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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.entity.model.Slot

// Мелкие элементы панели энергии. Вынесены, чтобы основная панель читалась
// как список строк, а не как дерево Box/Row.

@Composable
internal fun StepButton(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .height(28.dp)
            .background(
                if (enabled) Color(0xFF1E293B) else Color(0xFF141C2E),
                RoundedCornerShape(6.dp),
            )
            .border(
                1.dp,
                if (enabled) Color(0xFF334155) else Color(0xFF1B2537),
                RoundedCornerShape(6.dp),
            )
            .clickable(enabled = enabled) { onClick() }
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (enabled) EnergyColors.TextPrimary else Color(0xFF3E4C63),
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
internal fun BannerButton(label: String, accent: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(30.dp)
            .background(accent, RoundedCornerShape(6.dp))
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color(0xFFE2E8F0), fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

/** Последствия текущего выделения: эффективность и износ. */
@Composable
internal fun ConsequenceLine(slot: Slot, broken: Boolean) {
    val (text, color) = when {
        broken -> "Сломан — не работает" to EnergyColors.Broken
        !slot.enabled -> "Выключен" to EnergyColors.Disabled
        slot.energyAllocation == 0 -> "Нет энергии — не работает" to EnergyColors.Disabled
        slot.isUnderpowered ->
            "Эффективность ${(slot.efficiency * 100).toInt()}% · износа нет" to EnergyColors.Underpower
        slot.isOverdriven ->
            "Эффективность ${(slot.efficiency * 100).toInt()}% · ускоренный износ" to EnergyColors.Overdrive
        else -> "Номинальная мощность" to EnergyColors.TextMuted
    }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, color = color, fontSize = 11.sp)
    }
}
