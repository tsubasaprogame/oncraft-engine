package org.oncraft.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import org.oncraft.player.model.PlayerState
import org.oncraft.ship.model.ShipInstance
import org.oncraft.tick.model.TimeScale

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
    timeScale: TimeScale? = null,
    paused: Boolean = false,
    onTimeScaleChange: ((TimeScale) -> Unit)? = null,
    onTogglePause: (() -> Unit)? = null,
    onPauseAfterTurn: (() -> Unit)? = null,
    autoContinue: Boolean = false,
    onToggleAutoContinue: (() -> Unit)? = null,
    gameTime: String? = null,
    onSkipHour: (() -> Unit)? = null,
    onSettingsClick: (() -> Unit)? = null,
    // TD-65 §8: кнопки центрирования камеры.
    onCenterClick: (() -> Unit)? = null,
    onCenterNearestEnemy: (() -> Unit)? = null,
    onCenterFarthestEnemy: (() -> Unit)? = null,
    hasEnemies: Boolean = false,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0xCC0B1020))
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "${messages.get("ui.pilot")}: ${playerState.name}",
                color = Color(0xFFB0C4DE),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "${ship.name}",
                color = Color(0xFF4FC3F7),
                fontSize = 13.sp
            )
            Spacer(Modifier.width(8.dp))
            if (onMissionsClick != null) {
                SoundButton(
                    onClick = onMissionsClick,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text("📋 ${messages.get("ui.missions_short")}", fontSize = 10.sp)
                }
                Spacer(Modifier.width(8.dp))
            }
            if (onShipClick != null) {
                SoundButton(
                    onClick = onShipClick,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text("🛸 ${messages.get("ui.ship_short")}", fontSize = 10.sp)
                }
                Spacer(Modifier.width(8.dp))
            }
            if (onCenterClick != null) {
                SoundButton(
                    onClick = onCenterClick,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text("◎ ${messages.get("ui.center_short")}", fontSize = 10.sp)
                }
                Spacer(Modifier.width(4.dp))
            }
            if (onCenterNearestEnemy != null) {
                SoundButton(
                    onClick = onCenterNearestEnemy,
                    enabled = hasEnemies,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text("▲ ${messages.get("ui.enemy_near_short")}", fontSize = 10.sp)
                }
                Spacer(Modifier.width(4.dp))
            }
            if (onCenterFarthestEnemy != null) {
                SoundButton(
                    onClick = onCenterFarthestEnemy,
                    enabled = hasEnemies,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text("▼ ${messages.get("ui.enemy_far_short")}", fontSize = 10.sp)
                }
                Spacer(Modifier.width(8.dp))
            }
            // c.8.3: EN-кнопка убрана — язык в Settings (⚙).
        }
        if (timeScale != null && onTimeScaleChange != null && onTogglePause != null) {
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "${messages.get("ui.time_speed")}:",
                    color = Color(0xFF9E9E9E),
                    fontSize = 11.sp
                )
                Spacer(Modifier.width(8.dp))
                listOf(TimeScale.SLOW, TimeScale.NORMAL, TimeScale.FAST, TimeScale.VERY_FAST).forEach { scale ->
                    val selected = scale.value == timeScale.value
                    SoundButton(
                        onClick = { onTimeScaleChange(scale) },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "${scale.value}x",
                            fontSize = 10.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                }
                SoundButton(
                    onClick = { (onPauseAfterTurn ?: onTogglePause)?.invoke() },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = if (paused) messages.get("ui.resume") else messages.get("ui.pause"),
                        fontSize = 10.sp
                    )
                }
                if (onToggleAutoContinue != null) {
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .background(
                                if (autoContinue) Color(0xFF6A5AE0) else Color(0x33FFFFFF),
                                androidx.compose.foundation.shape.RoundedCornerShape(4.dp)
                            )
                            .pointerInput(Unit) {
                                detectTapGestures { onToggleAutoContinue() }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        if (autoContinue) {
                            Text("✓", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                    Text(
                        "Auto",
                        color = Color(0xFFB0C4DE),
                        fontSize = 12.sp,
                        modifier = Modifier.pointerInput(Unit) {
                            detectTapGestures { onToggleAutoContinue() }
                        }
                    )
                }
            }
        }
        // c.3.2: игровое время.
        if (gameTime != null) {
            Spacer(Modifier.height(4.dp))
            androidx.compose.foundation.layout.Row(
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "⏱ $gameTime",
                    color = Color(0xFFFFD54F),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                if (onSkipHour != null) {
                    Spacer(Modifier.width(8.dp))
                    SoundButton(
                        onClick = onSkipHour,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text("+1h", fontSize = 10.sp)
                    }
                }
                if (onSettingsClick != null) {
                    Spacer(Modifier.width(8.dp))
                    SoundButton(
                        onClick = onSettingsClick,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text("\u2699 ${messages.get("ui.settings_short")}", fontSize = 10.sp)
                    }
                }
            }
        }
        if (breadcrumb.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = breadcrumb,
                color = Color(0xFF9E9E9E),
                fontSize = 11.sp,
                fontWeight = FontWeight.Normal
            )
        }
        if (activeMissions.isNotEmpty()) {
            Spacer(Modifier.height(2.dp))
            activeMissions.take(3).forEach { line ->
                Text(
                    text = line,
                    color = Color(0xFF80CBC4),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Normal
                )
            }
            if (activeMissions.size > 3) {
                Text(
                    text = "... +${activeMissions.size - 3}",
                    color = Color(0xFF616161),
                    fontSize = 10.sp
                )
            }
        }
        // TD-21.1: tracked Activities (Skyrim-style HUD).
        if (trackedActivities.isNotEmpty()) {
            Spacer(Modifier.height(2.dp))
            trackedActivities.forEach { line ->
                Text(
                    text = "◉ $line",
                    color = Color(0xFFFFD54F),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Normal
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "${messages.get("ui.credits")}: ${playerState.credits}",
                color = Color(0xFFFFD54F),
                fontSize = 12.sp
            )
            Text(
                text = "${messages.get("ui.hp")}: ${ship.hullHp}/${ship.maxHullHp}  ${messages.get("ui.shield")}: ${ship.shieldHp}/${ship.maxShieldHp}",
                color = Color(0xFF80CBC4),
                fontSize = 12.sp
            )
            Text(
                text = "${messages.get("ui.fuel")}: ${"%.1f".format(ship.fuel)}/${"%.1f".format(ship.maxFuel)}",
                color = Color(0xFFFFA726),
                fontSize = 12.sp
            )
        }
        if (playerState.reputation.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = "${messages.get("ui.rep")}: " + playerState.reputation.entries.joinToString("  ") { "${it.key}: ${it.value}" },
                color = Color(0xFFCE93D8),
                fontSize = 11.sp
            )
        }
    }
}
