package org.oncraft.ui.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import org.oncraft.ui.desktop.render.AssetResolver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.galaxy.model.Facility
import org.oncraft.space.model.CelestialBody
import org.oncraft.i18n.Messages

/**
 * Экран заведения — хаб с диалогами, активностями.
 * 
 * После удаления mission-model: readyToTurnIn и objectiveHere удалены.
 */
@Composable
fun FacilityScreen(
    facility: Facility,
    body: CelestialBody,
    readyToTurnIn: List<Any> = emptyList(),
    objectiveHere: List<Any> = emptyList(),
    totalTasksCount: Int = 0,
    onBack: () -> Unit,
    onTalk: (() -> Unit)? = null,
    onTasks: (() -> Unit)? = null,
    onMarket: (() -> Unit)? = null,
    onTurnIn: (missionId: String) -> Unit,
    hangarShips: List<String> = emptyList(),
    messages: Messages,
    modifier: Modifier = Modifier
) {
    Box(modifier.fillMaxSize().background(Color(0xFF0B1020))) {
        val bg = AssetResolver.resolveByConvention(facility.id, "facilities/%s.png")
        if (bg != null) {
            Image(
                bitmap = bg,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
            Box(Modifier.fillMaxSize().background(Color(0x99000000)))
        }
        Column(
            modifier = Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Top
        ) {
            SoundButton(
                onClick = onBack,
                modifier = Modifier.align(Alignment.Start)
            ) {
                Text(messages.get("ui.back_to_planet", body.name))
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
                Spacer(Modifier.height(4.dp))
                Text(
                    text = facility.description,
                    color = Color(0xFF9E9E9E),
                    fontSize = 12.sp
                )
            }
            Spacer(Modifier.height(24.dp))

            // Legacy mission blocks removed — use Activity system instead

            // Buttons
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (onTalk != null) {
                    SoundButton(onClick = onTalk) {
                        Text(messages.get("ui.talk"))
                    }
                }
                if (onTasks != null) {
                    SoundButton(onClick = onTasks) {
                        Text("Задания")
                    }
                }
                if (onMarket != null) {
                    SoundButton(onClick = onMarket) {
                        Text(messages.get("ui.market"))
                    }
                }
            }
        }
    }
}