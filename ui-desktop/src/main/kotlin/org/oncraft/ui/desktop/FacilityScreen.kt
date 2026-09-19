package org.oncraft.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.galaxy.model.Facility
import org.oncraft.galaxy.model.Planet
import org.oncraft.i18n.Messages

/**
 * Экран заведения внутри планеты.
 * Пока заглушка — в 2.5f будет диалог.
 */
@Composable
fun FacilityScreen(
    facility: Facility,
    planet: Planet,
    onBack: () -> Unit,
    onTalk: (() -> Unit)? = null,
    onQuests: (() -> Unit)? = null,
    messages: Messages,
    modifier: Modifier = Modifier
) {
    Box(modifier.fillMaxSize().background(Color(0xFF0B1020))) {
        Column(
            modifier = Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Top
        ) {
            Button(
                onClick = onBack,
                modifier = Modifier.align(Alignment.Start)
            ) {
                Text(messages.get("ui.back_to_planet", planet.name))
            }
            Spacer(Modifier.height(24.dp))
            Text(
                text = facility.name,
                color = Color(0xFFFFD54F),
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = facility.type.name,
                color = Color(0xFFB0C4DE),
                fontSize = 13.sp
            )
            if (facility.description.isNotBlank()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = facility.description,
                    color = Color(0xFF9E9E9E),
                    fontSize = 12.sp
                )
            }
            if (onTalk != null) {
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = onTalk,
                    modifier = Modifier.align(Alignment.Start)
                ) {
                    Text(messages.get("ui.talk"))
                }
            }
            if (onQuests != null) {
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = onQuests,
                    modifier = Modifier.align(Alignment.Start)
                ) {
                    Text(messages.get("ui.quests"))
                }
            }
            Spacer(Modifier.height(32.dp))
            Text(
                text = messages.get("ui.coming_soon"),
                color = Color(0xFF616161),
                fontSize = 14.sp
            )
        }
    }
}
