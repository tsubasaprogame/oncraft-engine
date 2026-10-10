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
import org.oncraft.mission.model.MissionState

/**
 * Экран заведения — хаб с миссиями, квестами, диалогами.
 */
@Composable
fun FacilityScreen(
    facility: Facility,
    body: CelestialBody,
    readyToTurnIn: List<MissionState.Active> = emptyList(),
    objectiveHere: List<MissionState.Active> = emptyList(),
    totalTasksCount: Int = 0,
    onBack: () -> Unit,
    onTalk: (() -> Unit)? = null,
    onTasks: (() -> Unit)? = null,
    onMarket: (() -> Unit)? = null,
    onTurnIn: (missionId: String) -> Unit,
    // TD-79b: простой список NPC в ангаре этого объекта (без излишеств).
    // TODO: TD-XX player-hangar interaction (buy/sell/upgrade) — отдельный ТД.
    hangarShips: List<String> = emptyList(),
    messages: Messages,
    modifier: Modifier = Modifier
) {
    Box(modifier.fillMaxSize().background(Color(0xFF0B1020))) {
        // c.3.1 (TD-74): фон facility через AssetResolver — путь по id.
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
            // 1. Back button
            SoundButton(
                onClick = onBack,
                modifier = Modifier.align(Alignment.Start)
            ) {
                Text(messages.get("ui.back_to_planet", body.name))
            }
            Spacer(Modifier.height(24.dp))

            // 2. Facility title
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

            // 3. Block "Здесь" (приоритет)
            if (readyToTurnIn.isNotEmpty() || objectiveHere.isNotEmpty()) {
                Text(
                    text = messages.get("ui.here"),
                    color = Color(0xFFFFD54F),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(8.dp))

                // 3a. Ready to turn in (приоритет 1)
                if (readyToTurnIn.isNotEmpty()) {
                    Text(
                        text = "✓ ${messages.get("ui.ready_to_turn_in")}",
                        color = Color(0xFF4CAF50),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(4.dp))
                    readyToTurnIn.forEach { active ->
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(0xFF1A2F1A), androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
                                .padding(12.dp)
                        ) {
                            Text(
                                text = active.mission.title,
                                color = Color.White,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(Modifier.height(4.dp))
                            active.mission.objectives.forEach { obj ->
                                val mark = if (obj.done) "✓" else "○"
                                val color = if (obj.done) Color(0xFF4CAF50) else Color(0xFF9E9E9E)
                                Text(
                                    text = "  $mark ${obj.description}",
                                    color = color,
                                    fontSize = 11.sp
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            SoundButton(onClick = { onTurnIn(active.mission.id) }) {
                                Text(messages.get("ui.turn_in"))
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                }

                // 3b. Objective here (приоритет 2)
                if (objectiveHere.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "○ ${messages.get("ui.objective_here")}",
                        color = Color(0xFF80CBC4),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.height(4.dp))
                    objectiveHere.forEach { active ->
                        val next = active.nextObjective
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(0xFF1A1F2E), androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
                                .padding(12.dp)
                        ) {
                            Text(
                                text = active.mission.title,
                                color = Color.White,
                                fontSize = 14.sp
                            )
                            if (next != null) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = "  → ${next.description}",
                                    color = Color(0xFF80CBC4),
                                    fontSize = 11.sp
                                )
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                text = "  Progress: ${active.progressPercent}%",
                                color = Color(0xFF9E9E9E),
                                fontSize = 11.sp
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                    }
                    Spacer(Modifier.height(24.dp))
                }
            } else {
                Text(
                    text = messages.get("ui.no_content"),
                    color = Color(0xFF616161),
                    fontSize = 12.sp
                )
                Spacer(Modifier.height(24.dp))
            }

            // 4. Buttons
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onTalk != null) {
                    SoundButton(onClick = onTalk) {
                        Text(messages.get("ui.talk"))
                    }
                }
                if (onTasks != null && totalTasksCount > 0) {
                    SoundButton(onClick = onTasks) {
                        Text(messages.get("ui.work_here", totalTasksCount))
                    }
                }
                if (onMarket != null) {
                    SoundButton(onClick = onMarket) { Text("\uD83C\uDFEA") }
                }
            }

            // TD-79b: список кораблей в ангаре текущего объекта.
            // TODO: TD-XX player-hangar interaction (buy/sell/upgrade).
            if (hangarShips.isNotEmpty()) {
                Spacer(Modifier.height(24.dp))
                Text(
                    text = "\uD83D\uDE80 Ships in hangar",
                    color = Color(0xFFFFD54F),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(8.dp))
                hangarShips.forEach { name ->
                    Text(
                        text = "  \u2022 $name",
                        color = Color(0xFFB0C4DE),
                        fontSize = 13.sp
                    )
                }
            }
        }
    }
}
