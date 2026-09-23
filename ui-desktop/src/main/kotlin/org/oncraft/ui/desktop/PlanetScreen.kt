package org.oncraft.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.galaxy.model.Planet
import org.oncraft.i18n.Messages
import org.oncraft.space.model.CelestialBody

/**
 * Экран планеты: описание + facilities + кнопка взлёта.
 */
@Composable
fun PlanetScreen(
    body: CelestialBody,
    onTakeOff: () -> Unit,
    onFacilityClick: (facilityId: String) -> Unit,
    messages: Messages,
    modifier: Modifier = Modifier
) {
    Box(modifier.fillMaxSize().background(Color(0xFF0B1020))) {
        Column(
            modifier = Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Top
        ) {
            Button(
                onClick = onTakeOff,
                modifier = Modifier.align(Alignment.Start)
            ) {
                Text(messages.get("ui.take_off"))
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = body.name,
                color = Color(0xFFFFD54F),
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = messages.get("ui.planet_info", body.type, body.population),
                color = Color(0xFFB0C4DE),
                fontSize = 13.sp
            )
            if (body.description.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = planet.description,
                    color = Color(0xFF9E9E9E),
                    fontSize = 12.sp
                )
            }
            Spacer(Modifier.height(24.dp))
            Text(
                text = messages.get("ui.facilities"),
                color = Color(0xFFFFD54F),
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(8.dp))
            if (body.facilities.isEmpty()) {
                Text(messages.get("ui.none"), color = Color(0xFF9E9E9E), fontSize = 12.sp)
            } else {
                body.facilities.forEach { f ->
                    Button(
                        onClick = { onFacilityClick(f.id) },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
                    ) {
                        Text(messages.get("ui.facility_item", f.name, f.type), fontSize = 12.sp)
                    }
                }
            }
        }
    }
}
