package org.oncraft.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.i18n.Messages
import org.oncraft.mission.model.Mission
import org.oncraft.mission.model.MissionObjective
import org.oncraft.mission.model.MissionReward
import org.oncraft.mission.model.MissionState

@Composable
fun MissionScreen(
    available: List<Mission>,
    active: List<MissionState.Active>,
    completed: List<MissionState.Completed>,
    showAvailable: Boolean,
    onAccept: (missionId: String) -> Unit,
    onBack: () -> Unit,
    messages: Messages,
    modifier: Modifier = Modifier
) {
    val tabs = buildList {
        if (showAvailable) add("ui.mission_available" to available.size)
        add("ui.mission_active" to active.size)
        add("ui.mission_completed" to completed.size)
    }
    var tab by remember { mutableStateOf(0) }
    LaunchedEffect(showAvailable) { tab = 0 }

    Box(modifier.fillMaxSize().background(Color(0xFF0B1020))) {
        Column(
            modifier = Modifier.fillMaxSize().padding(32.dp).verticalScroll(rememberScrollState())
        ) {
            SoundButton(onClick = onBack, modifier = Modifier.align(Alignment.Start)) {
                Text("← ${messages.get("ui.back")}")
            }
            Spacer(Modifier.height(16.dp))
            Text(
                text = messages.get("ui.missions"),
                color = Color(0xFFFFD54F),
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(16.dp))

            // Tabs
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                tabs.forEachIndexed { idx, (key, count) ->
                    val isSelected = tab == idx
                    SoundButton(
                        onClick = { tab = idx },
                        colors = if (isSelected) ButtonDefaults.buttonColors()
                                 else ButtonDefaults.outlinedButtonColors(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text("${messages.get(key)} ($count)", fontSize = 12.sp)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))

            when (tab) {
                in 0 until tabs.size -> {
                    val (key, _) = tabs[tab]
                    when (key) {
                        "ui.mission_available" -> {
                            val stories = available.filter { it.isStory }
                            val contracts = available.filter { it.isContract }

                            if (stories.isEmpty() && contracts.isEmpty()) {
                                Text(messages.get("ui.mission_no_available"), color = Color(0xFF9E9E9E), fontSize = 13.sp)
                            } else {
                                if (stories.isNotEmpty()) {
                                    Text(messages.get("ui.missions_section"), color = Color(0xFFFFD54F), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.height(8.dp))
                                    stories.forEach { m ->
                                        MissionCard(
                                            title = m.title,
                                            description = m.description,
                                            objectives = m.objectives,
                                            reward = m.reward,
                                            progressPercent = null,
                                            onAction = { onAccept(m.id) },
                                            actionLabel = messages.get("ui.mission_accept"),
                                            messages = messages
                                        )
                                        Spacer(Modifier.height(8.dp))
                                    }
                                    Spacer(Modifier.height(16.dp))
                                }
                                if (contracts.isNotEmpty()) {
                                    Text(messages.get("ui.contracts_section"), color = Color(0xFFFFD54F), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.height(8.dp))
                                    contracts.forEach { m ->
                                        MissionCard(
                                            title = m.title,
                                            description = m.description,
                                            objectives = m.objectives,
                                            reward = m.reward,
                                            progressPercent = null,
                                            onAction = { onAccept(m.id) },
                                            actionLabel = messages.get("ui.mission_accept"),
                                            messages = messages
                                        )
                                        Spacer(Modifier.height(8.dp))
                                    }
                                }
                            }
                        }
                        "ui.mission_active" -> {
                            if (active.isEmpty()) {
                                Text(messages.get("ui.mission_no_active"), color = Color(0xFF9E9E9E), fontSize = 13.sp)
                            } else {
                                active.forEach { a ->
                                    MissionCard(
                                        title = a.mission.title,
                                        description = a.mission.description,
                                        objectives = a.mission.objectives,
                                        reward = a.mission.reward,
                                        progressPercent = a.progressPercent,
                                        onAction = null,
                                        actionLabel = null,
                                        messages = messages
                                    )
                                    Spacer(Modifier.height(8.dp))
                                }
                            }
                        }
                        "ui.mission_completed" -> {
                            if (completed.isEmpty()) {
                                Text(messages.get("ui.mission_no_completed"), color = Color(0xFF9E9E9E), fontSize = 13.sp)
                            } else {
                                completed.forEach { c ->
                                    MissionCard(
                                        title = c.mission.title,
                                        description = c.mission.description,
                                        objectives = c.mission.objectives,
                                        reward = c.mission.reward,
                                        progressPercent = 100,
                                        onAction = null,
                                        actionLabel = null,
                                        messages = messages
                                    )
                                    Spacer(Modifier.height(8.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MissionCard(
    title: String,
    description: String,
    objectives: List<MissionObjective>,
    reward: MissionReward,
    progressPercent: Int?,
    onAction: (() -> Unit)?,
    actionLabel: String?,
    messages: Messages
) {
    Column(
        Modifier.fillMaxWidth().background(Color(0xFF1A1F2E)).padding(16.dp)
    ) {
        Text(title, color = Color(0xFFFFD54F), fontSize = 16.sp, fontWeight = FontWeight.Bold)
        if (description.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(description, color = Color(0xFFE0E0E0), fontSize = 12.sp)
        }
        if (objectives.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text("${messages.get("ui.mission_objectives")}: ", color = Color(0xFFB0C4DE), fontSize = 11.sp)
            objectives.forEach { obj ->
                val mark = if (obj.done) "✓" else "○"
                val color = if (obj.done) Color(0xFF66BB6A) else Color(0xFF9E9E9E)
                Text("  $mark ${obj.description}", color = color, fontSize = 11.sp)
            }
        }
        if (reward.credits != 0L || reward.items.isNotEmpty() || reward.reputation.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text("${messages.get("ui.mission_reward")}: ", color = Color(0xFFB0C4DE), fontSize = 11.sp)
            if (reward.credits != 0L) {
                Text("  • ${reward.credits} cr", color = Color(0xFFFFD54F), fontSize = 11.sp)
            }
            reward.items.forEach { item ->
                Text("  • $item", color = Color(0xFFE0E0E0), fontSize = 11.sp)
            }
            reward.reputation.forEach { (faction, delta) ->
                val sign = if (delta > 0) "+" else ""
                Text("  • $faction $sign$delta", color = Color(0xFFCE93D8), fontSize = 11.sp)
            }
        }
        if (progressPercent != null) {
            Spacer(Modifier.height(8.dp))
            Text("Progress: $progressPercent%", color = Color(0xFF4FC3F7), fontSize = 11.sp)
        }
        if (onAction != null && actionLabel != null) {
            Spacer(Modifier.height(8.dp))
            SoundButton(onClick = onAction) {
                Text(actionLabel, fontSize = 12.sp)
            }
        }
    }
}
