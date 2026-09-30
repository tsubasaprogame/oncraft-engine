package org.oncraft.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityKind
import org.oncraft.activity.model.ActivityMeta
import org.oncraft.i18n.Messages
import org.oncraft.mission.model.Mission
import org.oncraft.quest.model.QuestMeta

/**
 * c.11.1: единый экран задач. Секции — Сюжет / История / Работа / Завершённые / Доступно.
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
    completedActivities: List<ActivityMeta>,
    onQuestClick: (fileName: String) -> Unit,
    onMissionClick: (missionId: String) -> Unit,
    onActivityClick: (activityId: String) -> Unit,
    onActivityAccept: (activityId: String) -> Unit,
    onActivityTrackToggle: (activityId: String) -> Unit,
    onActivityView: (activityId: String) -> Unit,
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
            val activeStory = activeActivities.filter { it.kind == ActivityKind.STORY || it.kind == ActivityKind.EVENT }
            if (quests.isNotEmpty() || storyMissions.isNotEmpty() || activeStory.isNotEmpty()) {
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
                activeStory.forEach { meta ->
                    val isReadyToTurnIn = meta.active?.readyToTurnIn == true
                    val prefix = when {
                        isReadyToTurnIn -> "★"
                        meta.active?.tracked == true -> "◉"
                        else -> "○"
                    }
                    val subtitle = if (isReadyToTurnIn) {
                        "Готово к сдаче — вернитесь к выдающему"
                    } else {
                        "${meta.completedSteps}/${meta.totalSteps} steps"
                    }
                    TaskRow(
                        tag = messages.get("ui.tag_story"),
                        tagColor = Color(0xFFFFA000),
                        title = "$prefix ${meta.title}",
                        subtitle = subtitle,
                        onClick = { onActivityClick(meta.id) }
                    )
                }
                Spacer(Modifier.height(20.dp))
            }

            // === ИСТОРИЯ ===
            val activeLore = activeActivities.filter { it.kind == ActivityKind.LORE }
            if (loreMissions.isNotEmpty() || activeLore.isNotEmpty()) {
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
                        val isReadyToTurnIn = meta.active?.readyToTurnIn == true
                        val prefix = when {
                            isReadyToTurnIn -> "★"
                            meta.active?.tracked == true -> "◉"
                            else -> "○"
                        }
                        val subtitle = if (isReadyToTurnIn) {
                            "Готово к сдаче — вернитесь к выдающему"
                        } else {
                            "${meta.completedSteps}/${meta.totalSteps} steps"
                        }
                        TaskRow(
                            tag = messages.get("ui.tag_lore"),
                            tagColor = Color(0xFF4DB6AC),
                            title = "$prefix ${meta.title}",
                            subtitle = subtitle,
                            onClick = { onActivityClick(meta.id) }
                        )
                    }
                Spacer(Modifier.height(20.dp))
            }

            // === РАБОТА ===
            val activeWork = activeActivities.filter { it.kind == ActivityKind.WORK }
            if (workMissions.isNotEmpty() || activeWork.isNotEmpty()) {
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
                activeWork.forEach { meta ->
                    val isReadyToTurnIn = meta.active?.readyToTurnIn == true
                    val prefix = when {
                        isReadyToTurnIn -> "★"
                        meta.active?.tracked == true -> "◉"
                        else -> "○"
                    }
                    val subtitle = if (isReadyToTurnIn) {
                        "Готово к сдаче — вернитесь к выдающему"
                    } else {
                        "${meta.completedSteps}/${meta.totalSteps} steps"
                    }
                    TaskRow(
                        tag = messages.get("ui.tag_work"),
                        tagColor = Color(0xFF90A4AE),
                        title = "$prefix ${meta.title}",
                        subtitle = subtitle,
                        onClick = { onActivityClick(meta.id) }
                    )
                }
                Spacer(Modifier.height(20.dp))
            }

            // === ЗАВЕРШЁННЫЕ ===
            if (completedActivities.isNotEmpty()) {
                var completedExpanded by remember { mutableStateOf(false) }
                // TD-21.6-d: Box+clickable вместо SoundButton — надёжнее для toggle.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            completedExpanded = !completedExpanded
                        }
                        .padding(vertical = 8.dp, horizontal = 4.dp)
                ) {
                    Text(
                        text = "Завершённые (${completedActivities.size})",
                        color = Color(0xFF78909C),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(Modifier.height(8.dp))
                if (completedExpanded) {
                    completedActivities.forEach { meta ->
                        TaskRow(
                            tag = "COMPLETED",
                            tagColor = Color(0xFF78909C),
                            title = "✓ ${meta.title}",
                            subtitle = "Завершено",
                            onClick = { onActivityView(meta.id) }
                        )
                    }
                }
                Spacer(Modifier.height(20.dp))
            }

            // === ДОСТУПНО ===
            if (availableActivities.isNotEmpty()) {
                SectionHeader("AVAILABLE", Color(0xFF66BB6A))
                availableActivities.forEach { activity ->
                    val rewardText = if (activity.reward.credits > 0) {
                        "Reward: ${activity.reward.credits} cr"
                    } else {
                        activity.description.take(40)
                    }
                    TaskRow(
                        tag = "AVAILABLE",
                        tagColor = Color(0xFF66BB6A),
                        title = activity.title,
                        subtitle = rewardText,
                        onClick = { onActivityAccept(activity.id) },
                    )
                }
            }
            Spacer(Modifier.height(20.dp))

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
private fun SectionHeader(title: String, color: Color, onClick: (() -> Unit)? = null) {
    if (onClick != null) {
        SoundButton(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)
        ) {
            Text(
                text = title,
                color = color,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold
            )
        }
    } else {
        Text(
            text = title,
            color = color,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold
        )
    }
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
