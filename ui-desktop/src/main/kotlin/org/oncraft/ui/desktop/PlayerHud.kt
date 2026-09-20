package org.oncraft.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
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
    onMissionsClick: (() -> Unit)? = null,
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
                Button(
                    onClick = onMissionsClick,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text("📋", fontSize = 12.sp)
                }
                Spacer(Modifier.width(8.dp))
            }
            Button(
                onClick = {
                    onLanguageChange(if (currentLanguage == "en") "ru" else "en")
                },
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 2.dp)
            ) {
                Text(currentLanguage.uppercase(), fontSize = 11.sp)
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
        Spacer(Modifier.width(4.dp))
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
            Spacer(Modifier.width(4.dp))
            Text(
                text = "${messages.get("ui.rep")}: " + playerState.reputation.entries.joinToString("  ") { "${it.key}: ${it.value}" },
                color = Color(0xFFCE93D8),
                fontSize = 11.sp
            )
        }
    }
}
