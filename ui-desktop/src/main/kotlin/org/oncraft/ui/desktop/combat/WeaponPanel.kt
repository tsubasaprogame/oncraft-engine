package org.oncraft.ui.desktop.combat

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Панель оружия в космосе (решение 2026-10-21, SR2-модель).
 *
 * Игрок нажимает кнопку внизу — выезжает полоса своих оружий-гексов.
 * Выбранный гекс поднимается и горит зелёным; повторный клик снимает выбор.
 * Дальше клик по врагу назначает ему цель: у врага появляется иконка оружия.
 *
 * Модель **не знает, сколько оружий**: список приходит из
 * `ModuleWeaponResolver.weaponsFor(ship)`. 1 пушка — 1 гекс, 7 — 7.
 *
 * Красные (сломан или нет энергии) выбрать нельзя.
 */
internal object WeaponPanelColors {
    val Idle = Color(0xFF64748B)
    val Selected = Color(0xFF22C55E)
    val Broken = Color(0xFFEF4444)
    val Assigned = Color(0xFF38BDF8)
    val Bg = Color(0xCC0F172A)
    val TextPrimary = Color(0xFFE2E8F0)
    val TextDim = Color(0xFF94A3B8)
    val Empty = Color(0xFF1E293B)
}

/** Одно оружие для показа в панели — плоский снимок, без зависимости от домена. */
data class WeaponChip(
    val slotIndex: Int,
    /** Подпись в гексе: `LAS1`, `MSL2`. */
    val label: String,
    val damage: Int,
    val range: Int,
    /** Заряжено ли: выключенный или обесточенный модуль рисовать красным. */
    val usable: Boolean,
    /** Текущая цель, если уже назначена. */
    val targetId: String? = null,
)

/**
 * Полоса гексов оружия.
 *
 * @param onToggle выбор/снятие выбора гекса (повторный клик по выбранному)
 */
@Composable
internal fun WeaponBar(
    weapons: List<WeaponChip>,
    selectedSlots: Set<Int>,
    onToggle: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .background(WeaponPanelColors.Bg, RoundedCornerShape(12.dp))
            .border(1.dp, Color(0xFF26324D), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (weapons.isEmpty()) {
            Text(
                "Нет оружия",
                color = WeaponPanelColors.TextDim,
                fontSize = 12.sp,
            )
        } else {
            weapons.forEach { w ->
                WeaponChipView(
                    chip = w,
                    selected = w.slotIndex in selectedSlots,
                    onToggle = { onToggle(w.slotIndex) },
                )
            }
        }
    }
}

@Composable
private fun WeaponChipView(chip: WeaponChip, selected: Boolean, onToggle: () -> Unit) {
    val accent = when {
        !chip.usable -> WeaponPanelColors.Broken
        selected -> WeaponPanelColors.Selected
        chip.targetId != null -> WeaponPanelColors.Assigned
        else -> WeaponPanelColors.Idle
    }
    // Выбранный гекс «приподнимается» — визуальный сдвиг вверх.
    Column(
        modifier = Modifier
            .padding(top = if (selected) 0.dp else 4.dp)
            .width(54.dp)
            .background(
                color = if (chip.usable) Color(0xFF111C33) else Color(0xFF2A1414),
                shape = RoundedCornerShape(8.dp),
            )
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = accent,
                shape = RoundedCornerShape(8.dp),
            )
            .clickable(enabled = chip.usable) { onToggle() }
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            chip.label,
            color = if (chip.usable) WeaponPanelColors.TextPrimary else WeaponPanelColors.Broken,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = if (chip.usable) "${chip.damage}" else "X",
            color = accent,
            fontSize = 10.sp,
        )
        Text(
            text = if (chip.usable) "${chip.range}" else "",
            color = WeaponPanelColors.TextDim,
            fontSize = 9.sp,
        )
        // Метка цели: короткий хвост shipId, чтобы было видно,
        // какое оружие на каком враге.
        if (chip.targetId != null) {
            Text(
                text = chip.targetId.takeLast(4),
                color = WeaponPanelColors.Assigned,
                fontSize = 8.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

/**
 * Кнопка внизу по центру: «Оружие».
 *
 * @param open панель раскрыта
 * @param hint подсказка справа от кнопки — что делать дальше
 */
@Composable
internal fun WeaponToggleButton(
    open: Boolean,
    weaponCount: Int,
    hint: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .background(
                if (open) Color(0xCC1E3A2E) else WeaponPanelColors.Bg,
                RoundedCornerShape(20.dp),
            )
            .border(
                1.dp,
                if (open) WeaponPanelColors.Selected else Color(0xFF334155),
                RoundedCornerShape(20.dp),
            )
            .clickable { onClick() }
            .padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (open) "Оружие: $weaponCount" else "Показать оружие",
            color = if (open) WeaponPanelColors.Selected else WeaponPanelColors.TextPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
        )
        if (hint != null) {
            Spacer(Modifier.width(10.dp))
            Text(hint, color = WeaponPanelColors.TextDim, fontSize = 11.sp)
        }
    }
}

/** Маленькая иконка выбранного оружия рядом с врагом (над целью). */
@Composable
internal fun EnemyWeaponBadge(label: String, accent: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .background(Color(0xCC111C33), RoundedCornerShape(6.dp))
            .border(1.dp, Color(0xFF334155), RoundedCornerShape(6.dp))
            .padding(horizontal = 5.dp, vertical = 2.dp),
    ) {
        Text(label, color = Color(0xFFE2E8F0), fontSize = 9.sp, fontWeight = FontWeight.Bold)
    }
}
