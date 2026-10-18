package org.oncraft.ui.desktop

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActiveActivity
import org.oncraft.activity.model.FinaleResult
import org.oncraft.activity.model.LogEntry
import org.oncraft.activity.model.StepPhase
import org.oncraft.activity.model.Voice
import org.oncraft.audio.AudioEngine
import org.oncraft.stat.model.StatConfig
import org.oncraft.stat.model.StatId

/**
 * TD-118 Фаза 2б: новый экран для квестов с statConfigId.
 * 
 * Layout сетка 2x3:
 * - Верхняя строка: Терминал (65%) + Живой лог (35%)
 * - Нижняя строка: Действия (35%) + Социалка (35%) + Статы (30%)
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

    val currentDay = currentStep?.day ?: 1

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0B1020))
    ) {
        // ═══════════════════════════════════════════
        // ВЕРХНЯЯ ЧАСТЬ (Терминал + Живой лог)
        // ═══════════════════════════════════════════
        Row(
            modifier = Modifier
                .weight(1f) // Верх занимает всё оставшееся место
                .fillMaxWidth()
                .padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // ЛЕВО: ТЕРМИНАЛ (65%)
            Column(
                modifier = Modifier
                    .weight(0.65f)
                    .fillMaxHeight()
                    .background(Color(0xFF0D111A), RoundedCornerShape(8.dp))
                    .border(1.dp, Color(0xFF3E5063), RoundedCornerShape(8.dp))
                    .padding(24.dp)
                    .verticalScroll(rememberScrollState()) // Скролл для текста
            ) {
                val ambientPool = activity.ambientEvents[currentStep?.phase?.name] ?: emptyList()
                if (ambientPool.isNotEmpty()) {
                    val ambientText = ambientPool[Math.abs((playerId.hashCode() + currentDay * 17)) % ambientPool.size]
                    Text("> $ambientText", color = Color(0xFF5C7C9E), fontSize = 12.sp, fontFamily = FontFamily.Monospace)
                    Spacer(Modifier.height(16.dp))
                }

                val sceneText = currentStep?.sceneText
                if (sceneText != null && sceneText.isNotBlank()) {
                    TypewriterText(
                        text = sceneText,
                        color = Color.White,
                        fontSize = 18.sp,
                        modifier = Modifier.padding(bottom = 24.dp)
                    )
                }

                // Реплики только текущего дня (QuestLogBuilder уже убрал SYSTEM)
                val currentDayEntries = entries.filter { it.day == currentDay && it.voice != org.oncraft.activity.model.Voice.SYSTEM }
                currentDayEntries.forEach { entry ->
                    val prefix = when (entry.voice) {
                        org.oncraft.activity.model.Voice.AUTHOR -> "n0de:"
                        org.oncraft.activity.model.Voice.CUSTOMER -> "аноним:"
                        org.oncraft.activity.model.Voice.COMPILER -> "compiler:"
                        else -> ""
                    }
                    val color = when (entry.voice) {
                        org.oncraft.activity.model.Voice.AUTHOR -> Color(0xFF90A4AE)
                        org.oncraft.activity.model.Voice.CUSTOMER -> Color(0xFF80CBC4)
                        org.oncraft.activity.model.Voice.COMPILER -> Color(0xFFB39DDB)
                        else -> Color.White
                    }

                    Text(
                        text = "$prefix ${entry.text}",
                        color = color,
                        fontSize = 16.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(bottom = 16.dp)
                    )
                }

                // Вывод провала сна
                if (active?.questStats?.get("sleep_failed") == 1 && currentStep?.phase == StepPhase.NIGHT_LORE) {
                    Text(
                        text = "[system] Вы не выдержали и уснули на 4 часа. Второе действие пропущено.",
                        color = Color(0xFFFFB74D),
                        fontSize = 15.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(bottom = 16.dp)
                    )
                }
            }

            // ПРАВО: ЖИВОЙ ЛОГ (35%)
            Column(
                modifier = Modifier
                    .weight(0.35f)
                    .fillMaxHeight()
                    .background(Color(0xFF0D111A), RoundedCornerShape(8.dp))
                    .border(1.dp, Color(0xFF3E5063), RoundedCornerShape(8.dp))
                    .padding(12.dp)
            ) {
                Text(
                    "── ЖИВОЙ ЛОГ ──",
                    color = Color(0xFF5C7C9E),
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                ChatLog(
                    systemEvents = extraLogEntries,
                    chatHistory = active?.botActionsLog ?: emptyList(),
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // ═══════════════════════════════════════════
        // НИЖНЯЯ ЧАСТЬ (Действия + Социалка + Статы)
        // ═══════════════════════════════════════════
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(420.dp) // Увеличили высоту, чтобы ничего не обрезалось
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // ЛЕВО: ДЕЙСТВИЯ (35%)
            Column(
                modifier = Modifier
                    .weight(0.35f)
                    .fillMaxHeight()
                    .background(Color(0xFF0D111A), RoundedCornerShape(8.dp)) // Добавили фон
                    .border(1.dp, Color(0xFF3E5063), RoundedCornerShape(8.dp)) // Добавили рамку
                    .padding(12.dp)
                    // Убрали verticalScroll, чтобы не ломать лэйаут
            ) {
                Text("ДЕЙСТВИЯ", color = Color.Gray, fontSize = 12.sp, modifier = Modifier.padding(bottom = 8.dp))
                
                val phaseLabel = when (currentStep?.phase) {
                    StepPhase.MORNING -> "УТРО"
                    StepPhase.EVENING -> "ВЕЧЕР · второе действие"
                    StepPhase.SLEEP -> "СОН"
                    StepPhase.FORK -> "ВЫБОР"
                    StepPhase.FINALE -> "ФИНАЛ"
                    StepPhase.NIGHT_LORE -> "НОЧЬ"
                    StepPhase.DEBRIEF -> "СБОРКА"
                    StepPhase.NEUTRAL, null -> null
                }
                if (phaseLabel != null) {
                    Text(phaseLabel, color = Color(0xFFFFD54F), fontSize = 11.sp, modifier = Modifier.padding(bottom = 6.dp))
                }

                currentStep?.choices?.forEach { choice ->
                    val isSleep = currentStep.phase == StepPhase.SLEEP
                    
                    // Формируем красивый текст с эффектами
                    val label = if (isSleep) {
                        when {
                            choice.text.contains("Рано") -> "${choice.text} · +100E, -10🔥"
                            choice.text.contains("Норма") -> "${choice.text} · +80E, -5🔥"
                            choice.text.contains("Поздно") -> "${choice.text} · +50E, полудействие"
                            choice.text.contains("Без сна") -> {
                                val current = active?.questStats?.get("stability") ?: 15
                                "${choice.text} · 🛡 $current/40, +30E, +25🔥"
                            }
                            else -> choice.text // Фоллбек
                        }
                    } else {
                        choice.text
                    }

                    SoundButton(
                        onClick = {
                            if (!isProcessing.value) {
                                isProcessing.value = true
                                onChooseChoice(choice.id)
                            }
                        },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    ) {
                        Text(label, color = Color.White)
                    }
                }
            }

            // ЦЕНТР: СОЦИАЛЬНОЕ (35%)
            Column(
                modifier = Modifier
                    .weight(0.35f)
                    .fillMaxHeight()
                    .background(Color(0xFF0D111A), RoundedCornerShape(8.dp)) // Добавили фон
                    .border(1.dp, Color(0xFF3E5063), RoundedCornerShape(8.dp)) // Добавили рамку
                    .padding(12.dp)
            ) {
                if (socialConfig != null && currentStep?.id != "d0_prologue") {
                    SocialWizardPanel(
                        socialConfig = socialConfig,
                        candidates = socialCandidates,
                        isUsedToday = isSocialUsedToday,
                        currentEnergy = active?.questStats?.get("energy") ?: 100,
                        onConfirm = onConfirmSocial
                    )
                } else {
                    Text("СОЦИАЛЬНОЕ", color = Color.Gray, fontSize = 12.sp)
                    Text("(в разработке)", color = Color.DarkGray, fontSize = 13.sp)
                }
            }

            // ПРАВО: СТАТЫ И ИНВЕНТАРЬ (30%)
            Column(
                modifier = Modifier
                    .weight(0.30f)
                    .fillMaxHeight()
                    .background(Color(0xFF0D111A), RoundedCornerShape(8.dp)) // Добавили фон
                    .border(1.dp, Color(0xFF3E5063), RoundedCornerShape(8.dp)) // Добавили рамку
                    .padding(12.dp)
            ) {
                if (statConfig != null) {
                    QuestStatsBar(
                        active = active,
                        statConfig = statConfig,
                        currentDay = currentDay,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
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

/**
 * Мессенджер-чат: системные — слева, игрок — слева, боты — справа.
 * Разные звуки для игрока и ботов, жёсткий парсинг sender.
 */
@Composable
fun ChatLog(
    systemEvents: List<LogEntry>,
    chatHistory: List<String>,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()

    val allMessages = remember(systemEvents, chatHistory) {
        val list = mutableListOf<String>()

        // 1. Сначала добавляем системные события (только те, что реально от системы, а не боты)
        systemEvents.filter { it.voice == Voice.SYSTEM && !it.text.startsWith("[bot_") }.forEach {
            list.add("[system] \"${it.text}\"")
        }
        // 2. Затем историю чата (там уже лежат сообщения игрока и ботов в формате [sender] "text")
        list.addAll(chatHistory)
        list.distinct()
    }

    // Автоскролл и звуки
    LaunchedEffect(allMessages.size) {
        if (allMessages.isNotEmpty()) {
            listState.animateScrollToItem(allMessages.size - 1)

            // Воспроизводим звук только если это не первое сообщение
            if (allMessages.size > 1) {
                val lastMsg = allMessages.last()
                try {
                    if (lastMsg.startsWith("[player]")) {
                        // Звук отправки твоего сообщения
                        AudioEngine.play("audio/ui/Bubble_Outburst.mp3")
                    } else {
                        // Звук получения сообщения от бота/системы
                        AudioEngine.play("audio/ui/Bubble_Paff.mp3")
                    }
                } catch (_: Exception) { /* Игнорируем ошибки звука */ }
            }
        }
    }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize().padding(horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        items(allMessages.size) { index ->
            val raw = allMessages[index]

            // ЖЁСТКИЙ ПАРСИНГ: берём всё между [ и ], обрезаем лишние пробелы и слова в скобках
            val senderRaw = raw.substringBefore("]").removePrefix("[").trim()
            val sender = senderRaw.substringBefore(" ") // Это отрежет "(k0s)" от "bot_1"

            val text = raw.substringAfter("]").trim().removeSurrounding("\"")

            when {
                sender == "system" -> SystemBubble(text)
                sender == "player" -> PlayerBubble(text)
                else -> BotBubble(sender, text)
            }
        }
    }
}

@Composable
private fun SystemBubble(text: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
        Column(
            modifier = Modifier
                .background(Color(0xFF252525), RoundedCornerShape(8.dp, 8.dp, 8.dp, 0.dp))
                .padding(8.dp)
                .widthIn(max = 260.dp)
        ) {
            Text(
                text = "@system",
                color = Color(0xFF9E9E9E),
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 2.dp)
            )
            Text(
                text = text,
                color = Color.LightGray,
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace
            )
        }
    }
}

@Composable
private fun PlayerBubble(text: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
        Column(
            modifier = Modifier
                .background(Color(0xFF3E3E7A), RoundedCornerShape(8.dp, 8.dp, 0.dp, 8.dp))
                .padding(8.dp)
                .widthIn(max = 260.dp)
        ) {
            Text(
                text = "@player",
                color = Color(0xFFB39DDB),
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 2.dp)
            )
            Text(text = text, color = Color.White, fontSize = 13.sp)
        }
    }
}

@Composable
private fun BotBubble(sender: String, text: String) {
    val color = when {
        sender.contains("bot_1") -> Color(0xFF64B5F6)
        sender.contains("bot_2") -> Color(0xFF81C784)
        else -> Color(0xFFE57373)
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Column(
            modifier = Modifier
                .background(Color(0xFF1E242E), RoundedCornerShape(8.dp, 8.dp, 8.dp, 0.dp))
                .padding(8.dp)
                .widthIn(max = 260.dp),
            horizontalAlignment = Alignment.End
        ) {
            Text(
                text = "@$sender",
                color = color,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 2.dp)
            )
            Text(
                text = text,
                color = Color.White,
                fontSize = 13.sp,
                textAlign = TextAlign.End
            )
        }
    }
}
