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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityKind
import org.oncraft.activity.model.ActivityMeta
import org.oncraft.i18n.Messages
import org.oncraft.mission.model.Mission
import org.oncraft.quest.model.QuestMeta

/**
 * c.11.1: единый экран задач. Три секции — Сюжет / История / Работа.
 * Сюжет — quests (.qmm) + missions(isStory). История — missions(isLore). Работа — missions(isContract).
 */
@Composable
fun TasksScreen(
    quests: List<QuestMeta>,
    storyMissions: List<Mission>,
    loreMissions: List<Mission>,
    workMissions: List<Mission>,
    activeActivities: List<ActivityMeta>,
    availableActivities: List<Activity>,
    onQuestClick: (fileName: String) -> Unit,
    onMissionClick: (missionId: String) -> Unit,
    onActivityClick: (activityId: String) -> Unit,
    onActivityAccept: (activityId: String) -> Unit,
    onBack: () -> Unit,
    messages: Messages,
    modifier: Modifier = Modifier
) {
    Box(modifier.fillMaxSize().background(Color(0xFF0B1020))) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(32.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.Top
        ) {
            SoundButton(
                onClick = onBack,
                modifier = Modifier.align(Alignment.Start)
            ) {
                Text("\u2190 ${messages.get("ui.back")}")
            }
            Spacer(Modifier.height(24.dp))
            Text(
                text = messages.get("ui.tasks_title", quests.size + storyMissions.size + loreMissions.size + workMissions.size + activeActivities.size + availableActivities.size),
                color = Color(0xFFFFD54F),
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(20.dp))

            // === СЮЖЕТ ===
            if (quests.isNotEmpty() || storyMissions.isNotEmpty()) {
                SectionHeader(messages.get("ui.tag_story"), Color(0xFFFFC107))
                quests.forEach { q ->
                    TaskRow(
                        tag = messages.get("ui.tag_story"),
                        tagColor = Color(0xFFFFC107),
                        title = q.title,
                        subtitle = q.fileName,
                        onClick = { onQuestClick(q.fileName) }
                    )
                }
                storyMissions.forEach { m ->
                    TaskRow(
                        tag = messages.get("ui.tag_story"),
                        tagColor = Color(0xFFFFC107),
                        title = m.title,
                        subtitle = m.description.take(80),
                        onClick = { onMissionClick(m.id) }
                    )
                }
                // TD-21: Activities — STORY/EVENT в СЮЖЕТ
                activeActivities
                    .filter { it.kind == ActivityKind.STORY || it.kind == ActivityKind.EVENT }
                    .forEach { meta ->
                        TaskRow(
                            tag = messages.get("ui.tag_story"),
                            tagColor = Color(0xFFFFA000),
                            title = meta.title,
                            subtitle = "${meta.completedSteps}/${meta.totalSteps} steps",
                            onClick = { onActivityClick(meta.id) }
                        )
                    }
                Spacer(Modifier.height(20.dp))
            }

            // === ИСТОРИЯ ===
            if (loreMissions.isNotEmpty()) {
                SectionHeader(messages.get("ui.tag_lore"), Color(0xFF80CBC4))
                loreMissions.forEach { m ->
                    TaskRow(
                        tag = messages.get("ui.tag_lore"),
                        tagColor = Color(0xFF80CBC4),
                        title = m.title,
                        subtitle = m.description.take(80),
                        onClick = { onMissionClick(m.id) }
                    )
                }
                // TD-21: Activities — LORE в ИСТОРИЯ
                activeActivities
                    .filter { it.kind == ActivityKind.LORE }
                    .forEach { meta ->
                        TaskRow(
                            tag = messages.get("ui.tag_lore"),
                            tagColor = Color(0xFF4DB6AC),
                            title = meta.title,
                            subtitle = "${meta.completedSteps}/${meta.totalSteps} steps",
                            onClick = { onActivityClick(meta.id) }
                        )
                    }
                Spacer(Modifier.height(20.dp))
            }

            // === РАБОТА ===
            if (workMissions.isNotEmpty()) {
                SectionHeader(messages.get("ui.tag_work"), Color(0xFFB0BEC5))
                workMissions.forEach { m ->
                    TaskRow(
                        tag = messages.get("ui.tag_work"),
                        tagColor = Color(0xFFB0BEC5),
                        title = m.title,
                        subtitle = "${m.reward.credits} cr",
                        onClick = { onMissionClick(m.id) }
                    )
                }
                // TD-21: Activities — WORK в РАБОТА
                activeActivities
                    .filter { it.kind == ActivityKind.WORK }
                    .forEach { meta ->
                        TaskRow(
                            tag = messages.get("ui.tag_work"),
                            tagColor = Color(0xFF90A4AE),
                            title = meta.title,
                            subtitle = "${meta.completedSteps}/${meta.totalSteps} steps",
                            onClick = { onActivityClick(meta.id) }
                        )
                    }
                Spacer(Modifier.height(20.dp))
            }

            // === ДОСТУПНО ===
            val availableWork = availableActivities.filter { it.kind == ActivityKind.WORK }
            val availableStory = availableActivities.filter { it.kind == ActivityKind.STORY || it.kind == ActivityKind.EVENT }
            val availableLore = availableActivities.filter { it.kind == ActivityKind.LORE }
            if (availableWork.isNotEmpty() || availableStory.isNotEmpty() || availableLore.isNotEmpty()) {
                if (availableStory.isNotEmpty()) {
                    SectionHeader("AVAILABLE", Color(0xFF66BB6A))
                    availableStory.forEach { activity ->
                        TaskRow(
                            tag = "AVAILABLE",
                            tagColor = Color(0xFF66BB6A),
                            title = activity.title,
                            subtitle = "Reward: ${activity.reward.credits} cr",
                            onClick = { onActivityAccept(activity.id) }
                        )
                    }
                    Spacer(Modifier.height(20.dp))
                }
                if (availableLore.isNotEmpty()) {
                    SectionHeader("AVAILABLE", Color(0xFF4DB6AC))
                    availableLore.forEach { activity ->
                        TaskRow(
                            tag = "AVAILABLE",
                            tagColor = Color(0xFF4DB6AC),
                            title = activity.title,
                            subtitle = "Reward: ${activity.reward.credits} cr",
                            onClick = { onActivityAccept(activity.id) }
                        )
                    }
                    Spacer(Modifier.height(20.dp))
                }
                if (availableWork.isNotEmpty()) {
                    SectionHeader("AVAILABLE", Color(0xFF81C784))
                    availableWork.forEach { activity ->
                        TaskRow(
                            tag = "AVAILABLE",
                            tagColor = Color(0xFF81C784),
                            title = activity.title,
                            subtitle = "Reward: ${activity.reward.credits} cr",
                            onClick = { onActivityAccept(activity.id) }
                        )
                    }
                    Spacer(Modifier.height(20.dp))
                }
            }

            if (quests.isEmpty() && storyMissions.isEmpty() && loreMissions.isEmpty() && workMissions.isEmpty() && activeActivities.isEmpty() && availableActivities.isEmpty()) {
                Text(
                    messages.get("ui.tasks_empty"),
                    color = Color(0xFF9E9E9E),
                    fontSize = 13.sp
                )
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String, color: Color) {
    Text(
        text = title,
        color = color,
        fontSize = 15.sp,
        fontWeight = FontWeight.Bold
    )
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun TaskRow(
    tag: String,
    tagColor: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    SoundButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = "[$tag] $title",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = subtitle,
                color = Color(0xFFB0C4DE),
                fontSize = 11.sp
            )
        }
    }
}
