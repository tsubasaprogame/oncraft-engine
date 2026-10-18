package org.oncraft.ui.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
    playerId: String,
    onAccept: () -> Unit,
    onChooseChoice: (choiceId: String) -> Unit,
    onBack: () -> Unit,
    onAbandon: () -> Unit,
    onToggleTracked: () -> Unit,
    onConfirmSocial: (String?, org.oncraft.social.model.SocialActionSpec) -> Unit,
    finaleResult: FinaleResult?,
    extraLogEntries: List<LogEntry> = emptyList()
) {
    // ── Финальный экран: показываем СРАЗУ, даже если active уже null ──
    if (finaleResult != null) {
        Box(
            Modifier.fillMaxSize().background(Color(0xFF0B1020)),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val color = if (finaleResult.isSuccess) Color(0xFF66BB6A) else Color(0xFFEF5350)
                Text(finaleResult.title, color = color, fontSize = 32.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(16.dp))
                Text(finaleResult.text, color = Color.LightGray, fontSize = 16.sp, textAlign = TextAlign.Center)
                Spacer(Modifier.height(32.dp))
                SoundButton(onClick = onBack) { Text("Вернуться к заданиям") }
            }
        }
        return
    }

    val showLoreArchive = remember { mutableStateOf(false) }
    
    // TD-130: блокировка кнопок пока движок обрабатывает шаг
    val isProcessing = remember { mutableStateOf(false) }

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

    val currentStep = active?.let { act -> activity.steps.firstOrNull { it.id == act.currentStepId } }
    
    // Сброс блокировки при смене шага
    LaunchedEffect(currentStep?.id) {
        isProcessing.value = false
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B1020))
    ) {
        // ═══════════════════════════════════════════
        // ВЕРХНЯЯ ЧАСТЬ (Сцена + Статус)
        // ═══════════════════════════════════════════
        val currentDay = currentStep?.day ?: 1
        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
            
            // ЛЕВО: ОСНОВНОЙ ЭКРАН (Сцена) - 65%
            Column(
                modifier = Modifier
                    .weight(0.65f)
                    .fillMaxHeight()
                    .padding(16.dp)
                    .background(Color(0xFF0D111A), androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                    .border(1.dp, Color(0xFF3E5063), androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                    .padding(24.dp)
            ) {
                val displayDay = if (currentStep == null) "5" else currentDay.toString()

                // Заголовок в стиле терминала
                Text(
                    "[ CORE_TERMINAL : day $displayDay ]",
                    color = Color(0xFF5C7C9E),
                    fontSize = 12.sp,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    modifier = Modifier.padding(bottom = 16.dp)
                )

                // Сама сцена (КР2 атмосфера - крупный текст, моноширинный шрифт)
                Text(
                    text = activity.description,
                    color = Color(0xFFB0C4DE), // Светло-стальной
                    fontSize = 15.sp,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    modifier = Modifier.padding(bottom = 24.dp)
                )

                // Атмосферное событие
                val ambientPool = activity.ambientEvents[currentStep?.phase?.name] ?: emptyList()
                val ambientText = if (ambientPool.isNotEmpty()) {
                    val index = kotlin.math.abs((playerId.hashCode() + currentDay * 17)) % ambientPool.size
                    ambientPool[index]
                } else null

                if (ambientText != null) {
                    Text(
                        text = "> $ambientText",
                        color = Color(0xFF5C7C9E),
                        fontSize = 12.sp,
                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                        modifier = Modifier.padding(bottom = 16.dp)
                    )
                }

                if (currentStep?.phase == StepPhase.DEBRIEF && statConfig != null) {
                    TeamDebriefPanel(
                        botStats = active?.botStats ?: emptyMap(),
                        statConfig = statConfig
                    )
                    Spacer(Modifier.height(24.dp))
                } else {
                    val sceneText = currentStep?.sceneText
                    if (sceneText != null && sceneText.isNotBlank()) {
                        TypewriterText(
                            text = sceneText,
                            color = Color.White,
                            fontSize = 18.sp,
                            modifier = Modifier.padding(bottom = 24.dp)
                        )
                    }
                }
                
                // TD-126 Task 3: Bot replies (extra log entries)
                if (extraLogEntries.isNotEmpty()) {
                    Spacer(Modifier.height(16.dp))
                    Text("── БОТЫ ──", color = Color(0xFF616161), fontSize = 11.sp,
                        modifier = Modifier.padding(bottom = 8.dp))
                    extraLogEntries.forEach { entry ->
                        TypewriterText(
                            text = entry.text,
                            color = Color(0xFF80CBC4),
                            fontSize = 12.sp,
                            modifier = Modifier.padding(bottom = 8.dp)
                        )
                    }
                }
                
                Spacer(Modifier.weight(1f))
            }

            // ПРАВО: СТАТУС - 35%
            Column(modifier = Modifier.weight(0.35f).fillMaxHeight().padding(top = 16.dp, end = 16.dp)) {
                val displayDay = if (currentStep == null) 5 else currentDay
                // TD-123: сообщение о результате NO_SLEEP
                active?.lastMessage?.let { msg ->
                    Text(
                        text = msg,
                        color = Color(0xFFFFB74D),
                        fontSize = 13.sp,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }
                StatusPanel(active = active, currentDay = displayDay)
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
                        StepPhase.DEBRIEF -> "СБОРКА"
                        StepPhase.NEUTRAL, StepPhase.NIGHT_LORE, null -> null
                    }
                    if (phaseLabel != null) {
                        Text(phaseLabel, color = Color(0xFFFFD54F), fontSize = 11.sp,
                            modifier = Modifier.padding(bottom = 6.dp))
                    }

                    val isSleepPhase = currentStep.phase == StepPhase.SLEEP
                    val mustDoSocial = isSleepPhase && !isSocialUsedToday

                    if (mustDoSocial) {
                        Text("⚠️ Сначала сделайте социальное действие", color = Color.Red, fontSize = 12.sp,
                            modifier = Modifier.padding(bottom = 8.dp))
                    }

                    currentStep.choices.forEach { choice ->
                        var isDisabled = mustDoSocial
                        val isReadLog = choice.text.contains("Читать лог", ignoreCase = true)
                        val label = if (currentStep.phase == StepPhase.SLEEP) {
                            val text = choice.text
                            if (text.contains("Рано")) {
                                "$text · +100E, -10🔥"
                            } else if (text.contains("Норма")) {
                                "$text · +80E, -5🔥"
                            } else if (text.contains("Поздно")) {
                                "$text · +50E, полудействие"
                            } else if (text.contains("Без сна")) {
                                val stability = active?.questStats?.get("stability") ?: 15
                                val noSleepNights = active?.noSleepNights ?: 0
                                "$text · 🛡 $stability/40, +30E, +25🔥"
                            } else {
                                text
                            }
                        } else {
                            choice.text
                        }

                        // TD-122: «Без сна» — блокируем при noSleepNights >= 3
                        if (currentStep.phase == StepPhase.SLEEP && choice.text.contains("Без сна")) {
                            val noSleepNights = active?.noSleepNights ?: 0
                            if (noSleepNights >= 3) isDisabled = true
                        }
                        SoundButton(
                            onClick = {
                                if (isReadLog) {
                                    showLoreArchive.value = true
                                } else if (!isDisabled && !isProcessing.value) {
                                    isProcessing.value = true
                                    onChooseChoice(choice.id)
                                }
                            },
                            enabled = !isDisabled && !isProcessing.value || isReadLog,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                            // TD-130: убираем изменение цвета при isProcessing — визуальное мигание
                        ) {
                            Text(label, color = Color.White)
                        }
                    }
                } else {
                    // Квест завершён, но мы всё ещё на экране
                    Text("Квест завершён.", color = Color.LightGray, fontSize = 14.sp)
                    SoundButton(onClick = onBack, modifier = Modifier.padding(top = 16.dp)) {
                        Text("Вернуться в список заданий")
                    }
                }
            }

            // ЦЕНТР: Социальные взаимодействия (35%)
            Column(modifier = Modifier.weight(0.35f).fillMaxHeight()) {
                val isPrologue = active?.currentStepId == "d0_prologue"
                if (isPrologue) {
                    Text("Команда появится после принятия контракта", color = Color.Gray, fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 12.dp))
                } else if (socialConfig != null && statConfig != null) {
                    val currentEnergy = active?.questStats?.get("energy") ?: 100
                    SocialWizardPanel(
                        socialConfig = socialConfig,
                        statConfig = statConfig,
                        candidates = socialCandidates,
                        isUsedToday = isSocialUsedToday,
                        currentEnergy = currentEnergy,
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

    // ── Оверлей: Архив логов ──
    if (showLoreArchive.value) {
        androidx.compose.ui.window.Dialog(onDismissRequest = { showLoreArchive.value = false }) {
            androidx.compose.material3.Surface(
                color = Color(0xFF0D111A),
                shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp)
            ) {
                Column(Modifier.width(700.dp).height(600.dp).padding(24.dp)) {
                    Text("АРХИВ ЛОГОВ", color = Color(0xFFFFD54F),
                        fontSize = 18.sp, modifier = Modifier.padding(bottom = 12.dp))
                    QuestLogPanel(entries = entries, modifier = Modifier.weight(1f).fillMaxWidth())
                    SoundButton(
                        onClick = { showLoreArchive.value = false },
                        modifier = Modifier.fillMaxWidth().padding(top = 12.dp)
                    ) {
                        Text("Закрыть архив")
                    }
                }
            }
        }
    }
}

/**
 * Эффект печатной машинки: текст появляется по одной букве.
 *
 * TD-130: защита от лишних рекомпозиций.
 * - remember(text) — ключ по содержимому, не hashcode.
 * - LaunchedEffect(text) — перезапускает анимацию только при смене текста.
 * - 20ms задержка — CPU не захлёбывается.
 */
@Composable
fun TypewriterText(
    text: String,
    color: Color,
    fontSize: androidx.compose.ui.unit.TextUnit,
    modifier: Modifier = Modifier
) {
    val displayedText = remember(text) { mutableStateOf("") }

    LaunchedEffect(text) {
        if (text.isEmpty()) return@LaunchedEffect
        displayedText.value = ""
        val chars = text.toCharArray()
        for (i in chars.indices) {
            displayedText.value += chars[i]
            kotlinx.coroutines.delay(20)
        }
    }

    Text(
        text = displayedText.value,
        color = color,
        fontSize = fontSize,
        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
        modifier = modifier
    )
}
