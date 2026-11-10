package org.oncraft.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.activity.engine.QuestLogBuilder
import org.oncraft.activity.engine.SceneLineResolver
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActiveActivity
import org.oncraft.activity.model.ConditionType
import org.oncraft.i18n.Messages

/**
 * TD-21: детальный экран Activity.
 * Показывает title, description, steps с прогрессом, reward, кнопки accept/abandon.
 */
@Composable
fun ActivityDetailScreen(
    activity: Activity?,
    active: ActiveActivity?,
    onAccept: () -> Unit,
    onAbandon: () -> Unit,
    onToggleTracked: () -> Unit,
    onCompleteTurnIn: () -> Unit,
    onChooseStep: (choiceId: String) -> Unit = {},
    playerFlags: Set<String> = emptySet(),
    // ACTIVITY Фаза 6: источники для подстановки в текст.
    playerCredits: Long = 0L,
    playerReputation: Map<String, Int> = emptyMap(),
    playerId: String = "",
    onBack: () -> Unit,
    messages: Messages,
    readOnly: Boolean = false,
    debugMode: Boolean = false,
    modifier: Modifier = Modifier,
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

            if (activity == null) {
                Text("Activity not found", color = Color.Red)
                return@Column
            }

            // Title
            Text(
                text = activity.title,
                color = Color(0xFFFFD54F),
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = activity.kind.name,
                color = Color(0xFFB0C4DE),
                fontSize = 13.sp
            )
            Spacer(Modifier.height(16.dp))

            // Description
            if (activity.description.isNotBlank()) {
                Text(
                    text = activity.description,
                    color = Color(0xFFE0E0E0),
                    fontSize = 14.sp
                )
                Spacer(Modifier.height(24.dp))
            }

            val currentStepId = active?.currentStepId
            val currentStep = activity.steps.firstOrNull { it.id == currentStepId }
            val isActive = active != null

            // Вычисляем текущий день из activeStep
            val currentStepDay = activity.steps
                .firstOrNull { it.id == active?.currentStepId }
                ?.day ?: 0

            // TD-122: QuestLogPanel — полный лог реплик за все дни.
            // Заменяет inline-рендер author/customer/compiler.
            val logEntries = remember(activity.id, active?.currentStepId, active?.questMode, playerFlags, playerId, active?.startedAtTick) {
                QuestLogBuilder.build(
                    activity = activity,
                    flags = playerFlags,
                    questMode = active?.questMode,
                    playerId = playerId,
                    startedAtTick = active?.startedAtTick ?: 0L,
                    currentDay = currentStepDay
                )
            }
            if (logEntries.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                QuestLogPanel(entries = logEntries)
                Spacer(Modifier.height(24.dp))
            }

            // TD-22-quest-corelib: сцена дня по флагам (variant-строки).
            val sceneText: String? = remember(
                activity.id,
                active?.currentStepId,
                playerFlags,
                playerCredits,
                playerReputation,
                active?.questStats,
            ) {
                val raw = if (currentStepDay > 0) {
                    SceneLineResolver.resolve(activity, currentStepDay, playerFlags)
                } else null
                // ACTIVITY Фаза 6: подстановка при рендере, не при загрузке.
                raw?.let {
                    org.oncraft.activity.model.PlaceholderResolver.resolve(
                        it,
                        org.oncraft.ui.desktop.text.PlayerPlaceholderContext(
                            credits = playerCredits,
                            reputation = playerReputation,
                            flags = playerFlags,
                            questStats = active?.questStats ?: emptyMap(),
                            day = currentStepDay,
                        ),
                    ).plain
                }
            }

            // TEMP DEBUG — убрать после проверки.
            // Только для активного квеста: на экране приёма отладочные
            // флаги — шум, владелец сообщил об этом как о дефекте.
            if (debugMode && isActive) {
                val flagSuffixesForDay = playerFlags
                    .filter { it.startsWith("corelib.day") }
                    .mapNotNull { f ->
                        val parts = f.split('.')
                        val flagDay = parts.getOrNull(1)?.removePrefix("day")?.toIntOrNull() ?: return@mapNotNull null
                        if (flagDay >= currentStepDay) null else parts.last()
                    }
                    .toSet()
                val resolvedKey = activity.daySceneVariants.keys.firstOrNull { key ->
                    key.startsWith("d$currentStepDay.") &&
                    key.removePrefix("d$currentStepDay.") != "default" &&
                    key.removePrefix("d$currentStepDay.") in flagSuffixesForDay
                } ?: "d$currentStepDay.default (fallback)"
                Text(
                    "DBG scene: $resolvedKey | flags: $flagSuffixesForDay",
                    fontSize = 10.sp,
                    color = Color.Yellow
                )
            }

            // Steps — показываем только если квест активен
            if (isActive) {
                Text(
                    text = "Steps",
                    color = Color(0xFFFFD54F),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(8.dp))

                activity.steps.forEachIndexed { idx, step ->
                    val isDone = if (readOnly) true else isStepDone(
                        activity, step.id, currentStepId, isActive,
                        readyToTurnIn = active?.readyToTurnIn == true,
                    )
                    val isCurrent = !readOnly && step.id == currentStepId
                    // TD-22-detail-hide-future: будущие шаги не показываем в основном списке.
                    if (!isDone && !isCurrent) return@forEachIndexed
                    val mark = when {
                        isDone -> "✓"
                        isCurrent -> "◉"
                        else -> "○"
                    }
                    val color = when {
                        isDone -> Color(0xFF4CAF50)
                        isCurrent -> Color(0xFF4FC3F7)
                        else -> Color(0xFF9E9E9E)
                    }
                    val isActiveStep = active?.currentStepId == step.id
                    val displayText = when {
                        isActiveStep && sceneText != null -> sceneText
                        isActiveStep && step.sceneText != null -> step.sceneText
                        else -> describeCondition(step.condition)
                    }
                    Text(
                        "  $mark $displayText",
                        color = Color(0xFFB0BEC5),
                        fontSize = 14.sp,
                        modifier = Modifier.padding(vertical = 4.dp),
                    )
                    if (step.id == currentStepId && active != null && active.progress > 0) {
                        Text(
                            text = "       Progress: ${active.progress}",
                            color = Color(0xFFB0BEC5),
                            fontSize = 11.sp
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    if (isActiveStep && step.choices.isNotEmpty() && !readOnly) {
                        Spacer(Modifier.height(8.dp))
                        step.choices.forEach { choice ->
                            SoundButton(
                                onClick = { onChooseStep(choice.id) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 2.dp),
                            ) {
                                Text(
                                    choice.text,
                                    color = Color(0xFFE0E0E0),
                                    fontSize = 14.sp,
                                )
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                    Spacer(Modifier.height(4.dp))
                }
            }

            // TEMP DEBUG — показывается на финальных шагах (finale_*)
            if (debugMode && currentStep?.id?.startsWith("finale_") == true) {
                val corelibFlags = playerFlags
                    .filter { it.startsWith("corelib.") }
                    .sorted()
                val suffixesForDay = { d: Int ->
                    corelibFlags
                        .mapNotNull { f ->
                            val parts = f.split('.')
                            val flagDay = parts.getOrNull(1)?.removePrefix("day")?.toIntOrNull() ?: return@mapNotNull null
                            if (flagDay >= d) null else parts.last()
                        }
                        .toSet()
                }

                val lines = buildList {
                    add("=== QUEST DEBUG ===")
                    add("flags (${corelibFlags.size}):")
                    corelibFlags.forEach { add("  $it") }
                    add("")
                    add("resolved scene per day:")
                    (1..5).forEach { d ->
                        val sfx = suffixesForDay(d)
                        val key = activity.daySceneVariants.keys
                            .firstOrNull { k ->
                                k.startsWith("d$d.") &&
                                k.removePrefix("d$d.") != "default" &&
                                k.removePrefix("d$d.") in sfx
                            } ?: "d$d.default"
                        add("  day $d → $key")
                    }
                    add("")
                    add("questMode: ${active?.questMode ?: "<null>"}")
                    add("finale step: ${currentStep.id}")
                }

                Text(
                    lines.joinToString("\n"),
                    fontSize = 10.sp,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    color = androidx.compose.ui.graphics.Color(0xFF00FF00),
                    modifier = Modifier.padding(top = 8.dp)
                )
            }

            Spacer(Modifier.height(24.dp))

            // Reward
            if (!activity.reward.isEmpty) {
                Text(
                    text = "Reward",
                    color = Color(0xFFFFD54F),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(8.dp))
                if (activity.reward.credits > 0) {
                    Text(
                        text = "${activity.reward.credits} cr",
                        color = Color(0xFFFFD54F),
                        fontSize = 13.sp
                    )
                }
                activity.reward.items.forEach { item ->
                    Text(
                        text = "${item.itemId} x${item.count}",
                        color = Color(0xFFE0E0E0),
                        fontSize = 13.sp
                    )
                }
                activity.reward.reputation.forEach { (fid, delta) ->
                    Text(
                        text = "$fid ${if (delta > 0) "+" else ""}$delta",
                        color = Color(0xFFCE93D8),
                        fontSize = 13.sp
                    )
                }
                Spacer(Modifier.height(24.dp))
            }

            // [DEBUG] полный список шагов — только при debugMode.
            // И только когда квест уже взят: на экране приёма (active == null)
            // список шагов — спойлер и визуальный шум, игрок ещё не
            // решил браться. Владелец сообщил об этом как о дефекте.
            if (debugMode && isActive) {
                Text(
                    "[debug] steps (${activity.steps.size})",
                    color = Color(0xFF546E7A),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                )
                activity.steps.forEach { step ->
                    val mark = when {
                        step.id == currentStepId -> "◉"
                        isStepDone(activity, step.id, currentStepId, isActive, readyToTurnIn = active?.readyToTurnIn == true) -> "✓"
                        else -> "○"
                    }
                    val day = if (step.day > 0) " d${step.day}" else ""
                    val ch = if (step.choices.isNotEmpty()) " ch=${step.choices.size}" else ""
                    Text(
                        "  $mark ${step.id}$day$ch",
                        color = Color(0xFF546E7A),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
                Spacer(Modifier.height(12.dp))
            }

            // Buttons
            if (!readOnly) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (active == null) {
                        SoundButton(onClick = onAccept) {
                            Text("Принять")
                        }
                    } else if (active.readyToTurnIn) {
                        SoundButton(
                            onClick = onCompleteTurnIn,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color(0xFF2E7D32),
                                contentColor = Color.White,
                            ),
                        ) { Text("★ Сдать") }
                        SoundButton(onClick = onToggleTracked) {
                            Text(if (active.tracked) "◉ Снять" else "○ Отслеживать")
                        }
                    } else {
                        SoundButton(onClick = onAbandon) {
                            Text("Отменить")
                        }
                        SoundButton(onClick = onToggleTracked) {
                            Text(if (active.tracked) "◉ Снять" else "○ Отслеживать")
                        }
                    }
                }
            }
        }
    }
}

/**
 * Проверяет, завершён ли шаг.
 * Если activity не активна — ни один шаг не выполнен.
 * Если активна, но currentStepId null — activity завершена.
 */
private fun isStepDone(
    activity: Activity,
    stepId: String,
    currentStepId: String?,
    isActive: Boolean,
    readyToTurnIn: Boolean = false,
): Boolean {
    if (!isActive) return false
    // TD-21.6-d: готова к сдаче — все шаги отмечены выполненными.
    if (readyToTurnIn) return true
    if (currentStepId == null) return true
    val curIdx = activity.steps.indexOfFirst { it.id == currentStepId }
    val stepIdx = activity.steps.indexOfFirst { it.id == stepId }
    return stepIdx >= 0 && curIdx >= 0 && stepIdx < curIdx
}

/**
 * Описывает условие шага текстом для UI.
 */
private fun describeCondition(condition: org.oncraft.activity.model.Condition): String {
    return when (condition.type) {
        ConditionType.TALK_TO -> "Talk to ${condition.npcId ?: "NPC"}"
        ConditionType.KILL -> "Kill ${condition.count} ${condition.factionId ?: "enemies"}"
        ConditionType.VISIT -> when {
            condition.facilityId != null -> "Visit ${condition.facilityId}"
            condition.planetId != null -> "Visit ${condition.planetId}"
            condition.systemId != null -> "Visit ${condition.systemId}"
            else -> "Visit"
        }
        ConditionType.DELIVER -> "Deliver ${condition.itemId}"
        ConditionType.WAIT -> "Wait"
        ConditionType.SCAN -> "Scan ${condition.targetId ?: "target"}"
        ConditionType.SURVIVE -> "Survive ${condition.ticks} ticks"
        ConditionType.ESCORT -> "Escort ${condition.targetId ?: "target"}"
        ConditionType.DEFEND -> "Defend ${condition.targetId ?: "target"}"
        ConditionType.CHOICE -> "Choice"
        ConditionType.FLAG_NOT_SET -> "Skip if ${condition.flag} is set"
        // ACTIVITY Фаза 5: циклы/повторы по счётчику посещений.
        ConditionType.STEP_VISITED -> buildString {
            append("Visited ${condition.visitedStepId ?: "?"}")
            append(" ${condition.visitedMin}..")
            append(
                if (condition.visitedMax == Int.MAX_VALUE) "∞"
                else condition.visitedMax.toString()
            )
            append(" times")
        }
        // ACTIVITY Фаза 5 (TD-237): шаг требует присутствия в локации.
        ConditionType.CHECK_LOCATION -> "Be at ${condition.locationId ?: "?"}"
    }
}
