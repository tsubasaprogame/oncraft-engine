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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.oncraft.activity.engine.QuestLogBuilder
import org.oncraft.activity.engine.SceneLineResolver
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActiveActivity
import org.oncraft.activity.model.FinaleResult
import org.oncraft.activity.model.FinaleType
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
    playerFlags: Set<String> = emptySet(),
    extraLogEntries: List<LogEntry> = emptyList(),
    // TD-166: отправка свободного сообщения в живой лог (без механики).
    onSendChatMessage: ((String) -> Unit)? = null,
    // TD-169: фраза от движка, которую надо набрать в поле и отправить.
    pendingPhrase: String? = null,
    // TD-169: анимация набора закончилась → теперь можно писать в лог.
    onPendingPhraseTyped: () -> Unit = {},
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

                // TD-134: объяснение причины финала — игрок не должен гадать, за что вылетел.
                finaleExplanation(finaleResult.type)?.let { why ->
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = why,
                        color = Color(0xFF9E9E9E),
                        fontSize = 13.sp,
                        fontStyle = FontStyle.Italic,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 24.dp)
                    )
                }

                val details = finaleResult.details
                if (details != null) {
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = details,
                        color = Color(0xFF9E9E9E),
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
                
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

    // TD-132: сцена дня по флагам (daySceneVariants) — приоритетнее Step.sceneText.
    val resolvedScene: String? = remember(activity.id, currentStep?.id, playerFlags) {
        if (currentDay > 0) SceneLineResolver.resolve(activity, currentDay, playerFlags) else null
    }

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
                    .verticalScroll(rememberScrollState())
            ) {
                // Берем только текущий день и чистим дубликаты
                // TD-163b: sceneText тоже участвует в дедупе — раньше n0de говорил
                // дважды (из sceneText и из authorLines) в одном окне.
                val sceneForDedupe = resolvedScene ?: currentStep?.sceneText
                val currentDayEntries = QuestLogBuilder.withoutDuplicatesOf(
                    entries
                        .filter { it.day == currentDay && it.voice != Voice.SYSTEM }
                        .distinctBy { "${it.voice}_${it.text.trim()}" },
                    sceneForDedupe
                )

                val fullDayText = buildString {
                    // 1. Амбиент
                    val ambientPool = activity?.ambientEvents?.get(currentStep?.phase?.name) ?: emptyList()
                    if (ambientPool.isNotEmpty()) {
                        val ambientText = ambientPool[Math.abs((playerId.hashCode() + currentDay * 17)) % ambientPool.size]
                        append("> $ambientText\n\n")
                    }

                    // 2. Сцена (variant-строка по флагам приоритетнее Step.sceneText)
                    val sceneText = resolvedScene ?: currentStep?.sceneText
                    if (sceneText?.isNotBlank() == true) {
                        append("$sceneText\n\n")
                    }

                    // 3. Реплики n0de, анонима и компилятора
                    currentDayEntries.forEach { entry ->
                        val prefix = when (entry.voice) {
                            Voice.AUTHOR -> "n0de:"
                            Voice.CUSTOMER -> "аноним:"
                            Voice.COMPILER -> "compiler:"
                            else -> ""
                        }
                        append("$prefix ${entry.text}\n\n")
                    }

                    // 4. Сообщение о результате сна.
                    // TD-134: раньше показывали только провал; успешный ролл и принудительное
                    // сгорание были невидимы — игрок не понимал, почему выгорание не растёт.
                    if (currentStep?.phase == StepPhase.NIGHT_LORE) {
                        when {
                            active?.questStats?.get("sleep_failed") == 1 ->
                                append("[system] Ролл провален (стабильность ниже порога). Ты уснул на 4 часа. Второе действие пропущено, выгорание не выросло.\n\n")
                            (active?.questStats?.get("no_sleep_nights") ?: 0) >= 3 ->
                                append("[system] Четвёртая ночь без сна. Выгорание достигло предела.\n\n")
                            active?.questStats?.get("can_do_evening") == 1 ->
                                append("[system] Ролл успешен. Ночь без сна засчитана: +25🔥, вечернее действие доступно.\n\n")
                        }
                    }
                }.trim()

                // Выводим единым блоком с анимацией
                // TD-164: blockId — ключ анимации. При смене шага ВНУТРИ дня текст
                // другой и печатается заново; повтор того же блока (например, при
                // перерисовке без смены шага) не перепечатывается.
                TypewriterText(
                    text = fullDayText,
                    blockId = "${activity.id}:${currentStep?.id ?: "none"}",
                    color = Color.White,
                    fontSize = 16.sp,
                    modifier = Modifier.fillMaxWidth()
                )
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
                    modifier = Modifier.weight(1f),
                    onSendMessage = onSendChatMessage,
                    // TD-169: фраза от движка ещё НЕ в логе — ChatInputBar
                    // сначала её набирает, потом зовёт onPhraseTyped.
                    pendingPlayerPhrase = pendingPhrase,
                    onPhraseTyped = { onPendingPhraseTyped() },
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

                // Проверяем, не нужно ли сделать соцдействие (блокируем Вечер, Ночь и Сон)
                val isSocialRequiredPhase = currentStep?.id?.contains("_sleep") == true || 
                                            currentStep?.id?.contains("_evening") == true || 
                                            currentStep?.id?.contains("_night") == true || 
                                            currentStep?.phase == StepPhase.SLEEP || 
                                            currentStep?.phase == StepPhase.EVENING || 
                                            currentStep?.phase == StepPhase.NIGHT_LORE

                val mustDoSocial = isSocialRequiredPhase && !isSocialUsedToday

                if (mustDoSocial) {
                    Text(
                        text = "⚠️ Сначала сделайте социальное действие (даже если это «Молчать»)",
                        color = Color(0xFFFFB74D),
                        fontSize = 12.sp,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }

                currentStep?.choices?.forEach { choice ->
                    val isSleep = currentStep.phase == StepPhase.SLEEP || 
                                  choice.text.contains("Рано") || 
                                  choice.text.contains("Норма") || 
                                  choice.text.contains("Поздно") || 
                                  choice.text.contains("Без сна")
                    
                    val label = if (isSleep) {
                        when {
                            choice.text.contains("Рано") -> "${choice.text} · +100E, -10🔥"
                            choice.text.contains("Норма") -> "${choice.text} · +80E, -5🔥"
                            choice.text.contains("Поздно") -> "${choice.text} · +50E, полудействие"
                            choice.text.contains("Без сна") -> {
                                val current = active?.questStats?.get("stability") ?: 15
                                val threshold = activity.sleepOptions
                                    .firstOrNull { it.requiresRoll }?.rollThreshold ?: 25
                                "${choice.text} · 🛡 $current/$threshold, +30E, +25🔥"
                            }
                            else -> choice.text
                        }
                    } else {
                        choice.text
                    }

                    // Блокируем КНОПКУ, если не сделано соцдействие
                    val isDisabled = mustDoSocial 

                    SoundButton(
                        onClick = {
                            // Жесткая проверка в самом клике
                            if (!isProcessing.value && !isDisabled) {
                                isProcessing.value = true
                                onChooseChoice(choice.id)
                            }
                        },
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        colors = if (isDisabled) androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Color(0xFF2E2E2E)) else androidx.compose.material3.ButtonDefaults.buttonColors()
                    ) {
                        Text(label, color = if (isDisabled) Color.Gray else Color.White)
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
                        // TD-139: fallback из resourceSchema (bid.start = 20 в corelib.json),
                        // а не хардкод — questStats не инициализируется до первого изменения.
                        currentBid = active?.questStats?.get("bid")
                            ?: statConfig?.resources?.findResource(StatId("bid"))?.start
                            ?: 20,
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
 *
 * TD-164: параметр [blockId] — ключ блока (activityId:stepId).
 * Если блок уже печатался в этой сессии экрана (например, рекомпозиция
 * или возврат на тот же шаг) — текст показывается сразу, без анимации.
 * При смене шага blockId другой → печать заново.
 */
@Composable
fun TypewriterText(
    text: String,
    blockId: String,
    color: Color,
    fontSize: androidx.compose.ui.unit.TextUnit,
    modifier: Modifier = Modifier
) {
    val displayedText = remember { mutableStateOf("") }
    // Набор уже проигранных блоков — переживает смену шага внутри экрана.
    val playedBlocks = remember { mutableStateOf<Set<String>>(emptySet()) }

    LaunchedEffect(text, blockId) {
        if (text.isEmpty()) return@LaunchedEffect

        if (blockId in playedBlocks.value) {
            // Повтор — без анимации, сразу целым текстом.
            displayedText.value = text
            return@LaunchedEffect
        }

        playedBlocks.value = playedBlocks.value + blockId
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
        // TD-168: плотный межстрочный интервал (1.15 вместо дефолтных ~1.4).
        // Тогда пустая строка между абзацами читается как разрыв, а не как
        // ещё одна строка текста. Ставить здесь больше — абзацы разъезжаются.
        lineHeight = fontSize * 1.15f,
        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
        modifier = modifier
    )
}

/**
 * Мессенджер-чат: системные — слева, игрок — слева, боты — справа.
 * Разные звуки для игрока и ботов, жёсткий парсинг sender.
 * Анимация появления сообщений: мгновенно для игрока/системы, с задержкой для ботов.
 */
@Composable
fun ChatLog(
    systemEvents: List<LogEntry>,
    chatHistory: List<String>,
    modifier: Modifier = Modifier,
    // TD-166: поле ввода — «0 механики, только антураж».
    // null — поле не показывается (обратная совместимость).
    onSendMessage: ((String) -> Unit)? = null,
    // TD-167: фраза, которую надо «набрать» в поле и отправить.
    // Приходит из пула соцдействия; поле при этом НЕ блокируется.
    pendingPlayerPhrase: String? = null,
    // TD-169: вызывается, когда анимация набора закончилась —
    // именно тогда сообщение реально попадает в чат.
    onPhraseTyped: (() -> Unit)? = null,
) {
    val listState = rememberLazyListState()
    val isTyping = remember { mutableStateOf(false) }

    // Полная история (то, что есть в данных)
    val allMessages = remember(systemEvents, chatHistory) {
        val list = mutableListOf<String>()
        systemEvents.filter { it.voice == Voice.SYSTEM && !it.text.startsWith("[bot_") }.forEach { 
            list.add("[system] \"${it.text}\"") 
        }
        list.addAll(chatHistory)
        list
    }

    // Сколько сообщений РЕАЛЬНО показано на экране
    val visibleCount = remember { mutableIntStateOf(0) }
    val isInitialLoad = remember { mutableStateOf(true) }

    LaunchedEffect(allMessages.size) {
        // 1. При первой загрузке — показываем всю историю мгновенно (без анимаций)
        if (isInitialLoad.value) {
            visibleCount.value = allMessages.size
            isInitialLoad.value = false
            return@LaunchedEffect
        }

        // 2. Для новых сообщений — показываем по одному с задержкой
        while (visibleCount.value < allMessages.size) {
            val msg = allMessages[visibleCount.value]
            val sender = msg.substringBefore("]").removePrefix("[").trim().substringBefore(" ")

            if (sender == "player" || sender == "system") {
                // Сообщения игрока и системные — мгновенно
                visibleCount.value++
                try { AudioEngine.play("audio/ui/Bubble_Outburst.mp3") } catch (e: Exception) {}
            } else {
                // Сообщения ботов — с анимацией "печатает..."
                isTyping.value = true
                kotlinx.coroutines.delay(1500)
                isTyping.value = false
                visibleCount.value++
                try { AudioEngine.play("audio/ui/Bubble_Paff.mp3") } catch (e: Exception) {}
            }

            // Автоскролл после каждого добавления
            listState.animateScrollToItem((visibleCount.value - 1).coerceAtLeast(0))
        }
    }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize().padding(horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        items(visibleCount.value) { index ->
            val raw = allMessages[index]
            val senderRaw = raw.substringBefore("]").removePrefix("[").trim()
            val senderId = senderRaw.substringBefore(" ")
            // TD-131: bot_1/2/3 — внутренние ID (ключи сейва), в UI показываем k0s/mur1/gr1m.
            val sender = BotNames.display(senderId)
            val text = raw.substringAfter("]").trim().removeSurrounding("\"")

            when {
                senderId == "system" -> SystemBubble(text)
                senderId == "player" -> PlayerBubble(text)
                else -> BotBubble(sender, text)
            }
        }

        // Индикатор "печатает..."
        if (isTyping.value) {
            item { TypingIndicator() }
        }
    }

    if (onSendMessage != null) {
        ChatInputBar(
            onSendMessage = onSendMessage,
            // TD-169: фраза из пула соцдействия — набирается в поле,
            // и только после окончания анимации зовётся onPhraseTyped().
            pendingText = pendingPlayerPhrase,
            onTyped = onPhraseTyped,
        )
    }
}

/**
 * TD-166: одна строка ввода под логом.
 * Ничего не делает кроме отправки — одна механика не затрагивается.
 *
 * TD-167: поле НЕ блокируется. Когда приходит [pendingText] (фраза из пула
 * соцдействия), она допечатывается в поле быстрой печатной машинкой и уходит
 * в чат — так игрок видит «как будто сам набрал». Свой ввод при этом не теряется:
 * игрок может продолжать писать, его текст восстанавливается после отправки.
 */
@Composable
private fun ChatInputBar(
    onSendMessage: (String) -> Unit,
    pendingText: String? = null,
    onTyped: (() -> Unit)? = null,
) {
    // Явный state: локальная функция submit + делегат var в Compose конфликтуют.
    val input = remember { mutableStateOf("") }
    // Что уже отыграно печатной машинкой — чтобы не повторять при рекомпозиции.
    val played = remember { mutableStateOf<String?>(null) }

    LaunchedEffect(pendingText) {
        if (pendingText == null) return@LaunchedEffect
        if (played.value == pendingText) return@LaunchedEffect
        played.value = pendingText

        // Сохраняем то, что игрок набрал сам — вернём после анимации.
        val draft = input.value
        input.value = ""

        for (ch in pendingText) {
            input.value += ch
            kotlinx.coroutines.delay(8)
        }
        // Пауза «перед отправкой», чтобы было видно, что сообщение ушло.
        kotlinx.coroutines.delay(120)
        input.value = draft
        // TD-169: только теперь сообщение реально идёт в чат.
        onTyped?.invoke()
    }

    val submit: () -> Unit = {
        val trimmed = input.value.trim()
        if (trimmed.isNotEmpty()) {
            onSendMessage(trimmed)
            input.value = ""
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        OutlinedTextField(
            value = input.value,
            onValueChange = { input.value = it },
            modifier = Modifier.weight(1f),
            singleLine = true,
            textStyle = androidx.compose.ui.text.TextStyle(fontSize = 12.sp, color = Color.White),
            placeholder = {
                Text("введите сообщение", fontSize = 12.sp, color = Color(0xFF5C7C9E))
            },
        )
        Spacer(Modifier.width(6.dp))
        SoundButton(onClick = { submit() }) {
            Text(">", color = Color.White, fontSize = 14.sp)
        }
    }
}

@Composable
fun TypingIndicator() {
    val dots = remember { mutableStateOf(".") }
    LaunchedEffect(Unit) {
        while (true) {
            dots.value = when (dots.value) {
                "." -> ".."
                ".." -> "..."
                else -> "."
            }
            kotlinx.coroutines.delay(400)
        }
    }

    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Text(
            text = "печатает${dots.value}",
            color = Color.Gray,
            fontSize = 12.sp,
            fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
            modifier = Modifier.padding(end = 16.dp, top = 4.dp)
        )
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

/**
 * TD-134: почему игра закончилась именно так.
 * Без этой строки игрок видит заголовок и текст, но не причину.
 */
private fun finaleExplanation(type: FinaleType): String? = when (type) {
    FinaleType.BURNED_OUT ->
        "Причина: выгорание > 100. Четыре ночи без сна подряд или накопленное выгорание от ложей и поимок."
    FinaleType.OWN ->
        "Причина: выгорание 75–100 при менее чем двух поимках. Ты дошёл сам, но уже на пределе."
    FinaleType.ITEM_FAIL ->
        "Причина: один из твоих параметров (стабильность / скорость / совместимость) упал до 0."
    FinaleType.ALMOST ->
        "Причина: команда недобрала до порога сдачи. Смотри математику ниже — Σ команды и порог."
    FinaleType.TOGETHER ->
        "Причина: команда взяла порог, ни одной ложи и ни одной кражи. Так бывает редко."
    FinaleType.CRACKED ->
        "Причина: команда взяла порог, но кто-то врал или крал. Результат есть, трещина осталась."
    FinaleType.DEAD_ENGINE ->
        "Причина: ни порог не взят, ни параметры не провалены. Заказчик просто ушёл."
}
