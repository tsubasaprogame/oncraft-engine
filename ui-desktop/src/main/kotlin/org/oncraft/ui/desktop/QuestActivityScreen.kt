package org.oncraft.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.text.style.TextAlign
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActiveActivity
import org.oncraft.activity.model.FinaleResult
import org.oncraft.activity.model.LogEntry
import org.oncraft.activity.model.StepPhase
import org.oncraft.stat.model.StatConfig
import org.oncraft.stat.model.StatId

/**
 * TD-118 Фаза 2б: новый экран для квестов с statConfigId.
 * 
 * Layout сетка 2×3:
 * - Верхняя строка: Лог (35%) + Сцена (65%)
 * - Нижняя строка: Действия (35%) + Социалка (35%) + Статы/Инвентарь (30%)
 */
@Composable
fun QuestActivityScreen(
    activity: Activity,
    active: ActiveActivity?,
    entries: List<LogEntry>,
    statConfig: StatConfig?,
    socialConfig: org.oncraft.social.model.SocialConfig?,
    socialCandidates: List<String>,
    isSocialUsedToday: Boolean,
    onAccept: () -> Unit,
    onChooseChoice: (choiceId: String) -> Unit,
    onBack: () -> Unit,
    onAbandon: () -> Unit,
    onToggleTracked: () -> Unit,
    onConfirmSocial: (String?, org.oncraft.social.model.SocialActionSpec) -> Unit,
    finaleResult: FinaleResult?
) {
    // ── Финальный экран (показывается после завершения квеста) ──
    if (finaleResult != null) {
        Box(
            Modifier.fillMaxSize().background(Color(0xFF0B1020)),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.width(600.dp)
            ) {
                val color = if (finaleResult.isSuccess) Color(0xFF66BB6A) else Color(0xFFEF5350)
                Text(finaleResult.title, color = color, fontSize = 32.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(24.dp))
                Text(
                    finaleResult.text,
                    color = Color.LightGray,
                    fontSize = 16.sp,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(32.dp))
                SoundButton(onClick = onBack) {
                    Text("Вернуться к заданиям", color = Color.White)
                }
            }
        }
        return
    }

    if (active == null) {
        Box(
            Modifier.fillMaxSize().background(Color(0xFF0B1020)),
            contentAlignment = androidx.compose.ui.Alignment.Center
        ) {
            Column(horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                Text(activity.title, color = Color(0xFFFFD54F), fontSize = 24.sp)
                Text(activity.description, color = Color.LightGray, fontSize = 16.sp,
                     modifier = Modifier.padding(16.dp))
                Spacer(Modifier.height(24.dp))
                
                SoundButton(onClick = onAccept) {
                    Text("Принять квест", color = Color.White)
                }
                
                Spacer(Modifier.height(16.dp))
                
                SoundButton(onClick = onBack) {
                    Text("← Вернуться к заданиям", color = Color.LightGray)
                }
            }
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B1020))
    ) {
        // ═══════════════════════════════════════════
        // ВЕРХНЯЯ ЧАСТЬ (Лог + Сцена)
        // ═══════════════════════════════════════════
        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
            // ЛЕВО: Лог (35%)
            Column(modifier = Modifier.weight(0.35f).fillMaxHeight().padding(16.dp)) {
                SoundButton(
                    onClick = onBack,
                    modifier = Modifier.padding(bottom = 16.dp)
                ) {
                    Text("← Назад", color = Color(0xFF80CBC4), fontSize = 14.sp)
                }
                
                Text(activity.title, color = Color(0xFFFFD54F), fontSize = 22.sp,
                    modifier = Modifier.padding(bottom = 4.dp))
                Text(activity.kind.name, color = Color.Gray, fontSize = 12.sp,
                    modifier = Modifier.padding(bottom = 16.dp))
                
                QuestLogPanel(entries = entries, modifier = Modifier.weight(1f).fillMaxWidth())
            }

            // ПРАВО: Сцена (65%)
            Column(
                modifier = Modifier
                    .weight(0.65f)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp)
            ) {
                Text(activity.description, color = Color.LightGray, fontSize = 14.sp,
                    modifier = Modifier.padding(bottom = 24.dp))

                val currentStep = active?.let { act -> activity.steps.firstOrNull { it.id == act.currentStepId } }
                val sceneText = currentStep?.sceneText
                if (sceneText != null && sceneText.isNotBlank()) {
                    Text(sceneText, color = Color.White, fontSize = 15.sp,
                        modifier = Modifier.padding(bottom = 24.dp))
                }
            }
        }

        // ═══════════════════════════════════════════
        // НИЖНЯЯ ЧАСТЬ (Действия + Социалка + Статы)
        // ═══════════════════════════════════════════
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(320.dp) // Фиксированная высота нижней панели
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // ЛЕВО: Выбор игрока (35%)
            Column(modifier = Modifier.weight(0.35f).fillMaxHeight().verticalScroll(rememberScrollState())) {
                Text("ДЕЙСТВИЯ", color = Color.Gray, fontSize = 12.sp,
                    modifier = Modifier.padding(bottom = 8.dp))
                
                val currentStep = active?.let { act ->
                    activity.steps.firstOrNull { it.id == act.currentStepId }
                }
                
                if (currentStep != null) {
                    // Phase-метка
                    val phaseLabel = when (currentStep.phase) {
                        StepPhase.MORNING -> "УТРО"
                        StepPhase.EVENING -> "ВЕЧЕР · второе действие"
                        StepPhase.SLEEP -> "СОН"
                        StepPhase.FORK -> "ВЫБОР"
                        StepPhase.FINALE -> "ФИНАЛ"
                        StepPhase.NEUTRAL, null -> null
                    }
                    if (phaseLabel != null) {
                        Text(phaseLabel, color = Color(0xFFFFD54F), fontSize = 11.sp,
                            modifier = Modifier.padding(bottom = 6.dp))
                    }

                    // Рендер choices
                    currentStep.choices.forEach { choice ->
                        val label = if (currentStep.phase == StepPhase.SLEEP &&
                                         choice.text.contains("Без сна")) {
                            val current = active?.questStats?.get("stability")
                                ?: statConfig?.schema?.findParameter(StatId.STABILITY)?.start
                                ?: 15
                            "${choice.text} · 🛡 $current/40"
                        } else {
                            choice.text
                        }
                        SoundButton(
                            onClick = { onChooseChoice(choice.id) },
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                        ) {
                            Text(label, color = Color.White)
                        }
                    }
                }
                
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SoundButton(onClick = onAbandon) {
                        Text("Отменить", color = Color(0xFFE57373))
                    }
                    SoundButton(onClick = onToggleTracked) {
                        val text = if (active?.tracked == true) "Снять" else "Отслеживать"
                        Text(text, color = Color(0xFF80CBC4))
                    }
                }
            }

            // ЦЕНТР: Социальные взаимодействия (35%)
            Column(modifier = Modifier.weight(0.35f).fillMaxHeight()) {
                if (socialConfig != null && statConfig != null) {
                    SocialWizardPanel(
                        socialConfig = socialConfig,
                        statConfig = statConfig,
                        candidates = socialCandidates,
                        isUsedToday = isSocialUsedToday,
                        onConfirm = onConfirmSocial
                    )
                } else {
                    Text("СОЦИАЛЬНОЕ", color = Color.Gray, fontSize = 12.sp,
                        modifier = Modifier.padding(bottom = 8.dp))
                    Text("(нет socialConfig)", color = Color.DarkGray, fontSize = 13.sp)
                }
            }

            // ПРАВО: Состояние и Инвентарь (30%)
            Column(modifier = Modifier.weight(0.30f).fillMaxHeight().verticalScroll(rememberScrollState())) {
                if (statConfig != null) {
                    val currentStep = active?.let { act -> activity.steps.firstOrNull { it.id == act.currentStepId } }
                    val currentDay = currentStep?.day ?: 1
                    val totalDays = activity.steps.map { it.day }.maxOrNull() ?: 5
                    
                    QuestStatsBar(
                        statConfig = statConfig,
                        questStats = active?.questStats ?: emptyMap(),
                        currentDay = currentDay,
                        totalDays = totalDays
                    )
                }
                
                Spacer(Modifier.height(16.dp))
                Text("── инвентарь ──", color = Color(0xFF616161), fontSize = 11.sp,
                    modifier = Modifier.padding(bottom = 8.dp))
                // Сюда добавим логику инвентаря позже
                Text("(пусто)", color = Color.DarkGray, fontSize = 12.sp)
            }
        }
    }
}
