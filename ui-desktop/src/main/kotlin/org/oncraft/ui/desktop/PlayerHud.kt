package org.oncraft.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.player.model.PlayerState
import org.oncraft.ship.model.ShipInstance

/**
 * HUD сверху: кредиты, корабль, HP, топливо, репутация.
 */
@Composable
fun PlayerHud(
    playerState: PlayerState.Active,
    ship: ShipInstance,
    currentLanguage: String,
    onLanguageChange: (String) -> Unit,
    messages: org.oncraft.i18n.Messages,
    breadcrumb: String,
    activeMissions: List<String>,
    trackedActivities: List<String> = emptyList(),
    onMissionsClick: (() -> Unit)? = null,
    onShipClick: (() -> Unit)? = null,
    // TD-63/TD-64: единая кнопка «Ход» (КР2-стиль).
    worldPhase: org.oncraft.session.api.WorldPhase? = null,
    onTurnClick: (() -> Unit)? = null,
    autoContinue: Boolean = false,
    onToggleAutoContinue: (() -> Unit)? = null,
    gameTime: String? = null,
    onSettingsClick: (() -> Unit)? = null,
    // TD-65 §8: кнопки центрирования камеры.
    onCenterClick: (() -> Unit)? = null,
    onCenterNearestEnemy: (() -> Unit)? = null,
    onCenterFarthestEnemy: (() -> Unit)? = null,
    hasEnemies: Boolean = false,
    modifier: Modifier = Modifier
) {
    // Тонкая полоска на весь экран
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .background(Color(0xFF1E1E1E))
            .padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // ── ЛЕВАЯ ЧАСТЬ: Навигация и локация ──
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Локация
            Text(
                text = breadcrumb.ifBlank { "${messages.get("ui.pilot")}: ${playerState.name}" },
                color = Color(0xFF80CBC4),
                fontSize = 12.sp
            )

            // Компактные кнопки навигации
            if (onMissionsClick != null) {
                SoundButton(onClick = onMissionsClick) {
                    Text("📋 ${messages.get("ui.missions_short")}", fontSize = 12.sp, color = Color.White)
                }
            }
            if (onShipClick != null) {
                SoundButton(onClick = onShipClick) {
                    Text("🚀 ${messages.get("ui.ship_short")}", fontSize = 12.sp, color = Color.White)
                }
            }
            if (onCenterClick != null) {
                SoundButton(onClick = onCenterClick) {
                    Text("🎯", fontSize = 12.sp, color = Color.White)
                }
            }
        }

        // ── ЦЕНТРАЛЬНАЯ ЧАСТЬ: Время и Ход ──
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (gameTime != null) {
                Text(gameTime, color = Color.White, fontSize = 12.sp)
            }

            if (onTurnClick != null) {
                SoundButton(onClick = onTurnClick) {
                    val resolving = worldPhase == org.oncraft.session.api.WorldPhase.RESOLVING
                    val text = if (resolving) messages.get("ui.turn_break")
                               else messages.get("ui.turn_start")
                    Text(text, fontSize = 12.sp, color = Color(0xFFFFD54F))
                }
            }

            if (onToggleAutoContinue != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = autoContinue,
                        onCheckedChange = { onToggleAutoContinue() },
                        modifier = Modifier.graphicsLayer {
                            scaleX = 0.7f
                            scaleY = 0.7f
                        },
                        colors = CheckboxDefaults.colors(
                            checkedColor = Color(0xFF80CBC4),
                            uncheckedColor = Color.Gray
                        )
                    )
                    Text("Auto", color = Color.Gray, fontSize = 11.sp)
                }
            }

            if (onSettingsClick != null) {
                SoundButton(onClick = onSettingsClick) {
                    Text("⚙️", fontSize = 12.sp, color = Color.Gray)
                }
            }
        }

        // ── ПРАВАЯ ЧАСТЬ: Ресурсы ──
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = "${messages.get("ui.credits")}: ${playerState.credits}",
                color = Color(0xFFFFD54F),
                fontSize = 12.sp
            )
            Text(
                text = "${messages.get("ui.hp")}: ${ship.hullHp}/${ship.maxHullHp}",
                color = Color(0xFF66BB6A),
                fontSize = 12.sp
            )
            // Решение 2026-10-24: щит — не полоска HP, а процентная редукция.
            // Показываем оба параметра редукции всегда, даже когда они 0:
            // игрок должен видеть, что защиты нет, а не гадать по отсутствию строки.
            Text(
                text = "${messages.get("ui.shield_reduction")}: ${ship.stats["shieldReduction"] ?: 0}%",
                color = Color(0xFF80CBC4),
                fontSize = 12.sp
            )
            Text(
                text = "${messages.get("ui.hull_armor")}: ${ship.stats["hullArmor"] ?: 0}",
                color = Color(0xFF90A4AE),
                fontSize = 12.sp
            )
            Text(
                text = "${messages.get("ui.fuel")}: ${"%.1f".format(ship.fuel)}/${"%.1f".format(ship.maxFuel)}",
                color = Color(0xFFFFB74D),
                fontSize = 12.sp
            )
        }
    }
}
