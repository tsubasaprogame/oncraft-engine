package org.oncraft.ui.desktop

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import org.oncraft.activity.model.PanelConfig
// ACTIVITY Фаза 6: подстановка значений состояния в текст.
import org.oncraft.activity.model.PlaceholderResolver
import org.oncraft.ui.desktop.text.PlaceholderRenderer
import org.oncraft.ui.desktop.minigame.BomberScreen
import org.oncraft.ui.desktop.minigame.MinigameConfigLoader
import org.oncraft.ui.desktop.minigame.MinigameSession
import org.oncraft.ui.desktop.text.PlayerPlaceholderContext
import org.oncraft.ui.desktop.activity.ImageView
import org.oncraft.ui.desktop.activity.ViewSwitcher
// ACTIVITY Фаза 5 (TD-237): индикатор стадии и строка цели.
import org.oncraft.ui.desktop.activity.QuestStageBanner
import org.oncraft.ui.desktop.activity.StepObjectiveLine
import org.oncraft.activity.engine.QuestLogBuilder
import org.oncraft.activity.engine.SceneLineResolver
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActiveActivity
import org.oncraft.activity.model.ChatAuthor
import org.oncraft.activity.model.ChatMessage
import org.oncraft.activity.model.FinaleResult
import org.oncraft.activity.model.FinaleType
import org.oncraft.activity.model.InputSpec
import org.oncraft.activity.model.LogEntry
import org.oncraft.activity.model.StepPhase
import org.oncraft.activity.model.Voice
import org.oncraft.audio.AudioEngine
import org.oncraft.stat.model.StatConfig
import org.oncraft.stat.model.StatId
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive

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
    // TD-196: строка прогресса соцдействий дня, напр. "2/3". Пустая — лимит не задан.
    socialProgress: String = "",
    playerId: String,
    onAccept: () -> Unit,
    onChooseChoice: (choiceId: String) -> Unit,
    onBack: () -> Unit,
    onAbandon: () -> Unit,
    onToggleTracked: () -> Unit,
    onConfirmSocial: (String?, org.oncraft.social.model.SocialActionSpec) -> Unit,
    // ACTIVITY Фаза 5: исход мини-игры. Строка — чтобы экран не зависел
    // от того, какая именно игра его вызвала.
    onCompleteMinigame: (outcome: String) -> Unit = {},
    onSubmitInput: (String) -> Unit = {},
    finaleResult: FinaleResult?,
    playerFlags: Set<String> = emptySet(),
    /**
     * ACTIVITY Фаза 4b: состояние группы для вкладки «ОБЩЕЕ».
     *
     * `null` в соло — переключатель вкладок тогда не рисуется вообще.
     */
    playerGroup: org.oncraft.activity.model.GroupActivity? = null,
    // ACTIVITY Фаза 6: источники для подстановки в текст.
    // Переданы отдельными параметрами, а не PlayerState: экран не должен
    // зависеть от всего мира игрока ради двух чисел.
    playerCredits: Long = 0L,
    playerReputation: Map<String, Int> = emptyMap(),
    extraLogEntries: List<LogEntry> = emptyList(),
    // TD-166: отправка свободного сообщения в живой лог (без механики).
    onSendChatMessage: ((String) -> Unit)? = null,
    // TD-169: фраза от движка, которую надо набрать в поле и отправить.
    pendingPhrase: String? = null,
    // TD-169: анимация набора закончилась → теперь можно писать в лог.
    onPendingPhraseTyped: () -> Unit = {},
    // TD-213: задержка реплик бота (мс).
    botMessageDelayMs: Long = 1500,
    // ACTIVITY Фаза 4a: каталог картинок для панели IMAGE.
    imageManifest: org.oncraft.activity.model.ImageManifest =
        org.oncraft.activity.model.ImageManifest(),
    // ACTIVITY Фаза 4a: корень content/images. Отдельный параметр, а не
    // константа: тесты подставляют временный каталог, не трогая настоящий.
    imagesBaseDir: java.io.File = java.io.File("content/images"),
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

    // TD-228: записи n0de и compiler для кнопки «Прочитать лог».
    // Раньше QuestLogBuilder был только импортирован — entries нигде не
    // объявлялся, и кнопка открывала пустой список. Теперь строки голосов
    // собираются здесь, ровно для текущего шага.
    val logEntries = remember(
        activity.id,
        active?.currentStepId,
        active?.questMode,
        playerFlags,
        active?.startedAtTick,
    ) {
        val act = active ?: return@remember emptyList()
        QuestLogBuilder.build(
            activity = activity,
            flags = playerFlags,
            questMode = act.questMode,
            playerId = playerId,
            startedAtTick = act.startedAtTick,
            currentDay = activity.steps.firstOrNull { it.id == act.currentStepId }?.day ?: 1,
            stepId = act.currentStepId,
        )
    }

    // TD-231: текст голосов — вычисляем ВСЕГДА, не только при открытой вкладке.
    // Иначе при смене шага на открытой вкладке «АРХИВ» текст остаётся старый.
    //
    // Архив есть только у квестов, у которых голоса n0de/compiler вообще
    // бывают: `compilerLines` в контенте или непустой лог при запуске.
    // Раньше заголовок был вшит в код, и кнопка «Прочитать архив» висела
    // даже в квестах без голосов — например, в стенде механик.
    val loreText: String? = run {
        val hasVoices = activity.compilerLines.isNotEmpty() ||
            activity.authorLines.isNotEmpty() ||
            logEntries.isNotEmpty()
        if (!hasVoices) return@run null

        val header = "ПРОЧИТАТЬ ЛОГ\n\n" +
            "n0de — голос из мёртвой сети, автор кода 2003 года.\n" +
            "compiler — старый компилятор, говорит сухо и редко.\n"
        val body = if (logEntries.isEmpty()) {
            "\nПока тихо. Никто ничего не сказал."
        } else {
            logEntries.joinToString("\n\n") { "${it.voice.name.lowercase()}: ${it.text}" }
        }
        header + body
    }
    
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

    // TD-132: сцена дня по флагам (daySceneVariants) — приоритет Step.sceneText.
    // Шаг d0_prologue имеет sceneText — берём его напрямую.
    // Шаги без sceneText (d1_morning и далее) — резолвим по дню через flags.
    val resolvedScene: String? = remember(activity.id, currentStep?.id, playerFlags) {
        currentStep?.sceneText
            ?: if (currentDay > 0) SceneLineResolver.resolve(activity, currentDay, playerFlags) else null
    }

    // ACTIVITY Фаза 6: подстановка значений состояния в текст.
    //
    // Резолв идёт ЗДЕСЬ, при рендере, а не при загрузке контента:
    // «350 кредитов» обязано стать «250», когда игрок потратит 100.
    //
    // Ключ remember включает кредиты и репутацию — иначе после покупки
    // текст остался бы прежним до смены шага.
    val placeholderContext = remember(playerCredits, playerReputation, playerFlags, currentDay, active) {
        PlayerPlaceholderContext(
            credits = playerCredits,
            reputation = playerReputation,
            flags = playerFlags,
            questStats = active?.questStats ?: emptyMap(),
            day = currentDay,
        )
    }
    val resolvedSceneBound: androidx.compose.ui.text.AnnotatedString? =
        remember(resolvedScene, placeholderContext) {
            // ACTIVITY Фаза 6: подсветка обязана дойти до экрана.
            // Раньше здесь брался `.plain` и `FragmentKind` терялся —
            // текст подставлялся, но все значения были одного цвета.
            resolvedScene?.let { PlaceholderRenderer.render(it, placeholderContext) }
        }

    // ═══════════════════════════════════════════
    // ACTIVITY Фаза 4a: выбор вёрстки.
    //
    // `screenConfig == null` — 7 активностей без конфига живут на прежней
    // захардкоженной сетке (терминал + лог, действия + социалка + статы).
    // Это не «старый путь на удаление»: вёрстка работает и менять её нет
    // причины. Конфиг включает панельный режим только там, где он объявлен.
    // ═══════════════════════════════════════════
    val screenConfig = activity.screenConfig
    if (screenConfig != null && screenConfig.panels.isNotEmpty()) {
        /**
         * Режим игры из состояния активности: `group` (групповой квест) или
         * `solo`. `ScreenConfig.panelsFor` отдаёт `variants[mode]`, если он
         * объявлен, иначе общий набор `panels`.
         */
        val questMode = active?.questMode
        val panels = screenConfig.panelsFor(questMode)

        // Выбранный таб живёт в UI-состоянии и сбрасывается при смене
        // набора панелей: иначе после перехода solo → group индекс может
        // указывать на отсутствующую панель.
        var selectedTab by remember(questMode, panels.size) { mutableStateOf(0) }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFF0B1020))
                .padding(16.dp)
        ) {
            ViewSwitcher(
                panels = panels,
                selectedTab = selectedTab,
                onTabSelected = { selectedTab = it },
                modifier = Modifier.fillMaxSize(),
            ) { panel ->
                when (panel.type) {
                    org.oncraft.activity.model.PanelType.CHAT -> ChatLog(
                        chatMessages = active?.chatLog ?: emptyList(),
                        modifier = Modifier.fillMaxSize(),
                        onSendMessage = onSendChatMessage,
                        pendingPlayerPhrase = pendingPhrase,
                        onPhraseTyped = { onPendingPhraseTyped() },
                        botMessageDelayMs = botMessageDelayMs,
                    )

                    org.oncraft.activity.model.PanelType.IMAGE -> ImageView(
                        imageId = currentStep?.imageId,
                        manifest = imageManifest,
                        imagesBaseDir = imagesBaseDir,
                        modifier = Modifier.fillMaxSize(),
                    )

                    org.oncraft.activity.model.PanelType.TEXT -> Column(
                        modifier = Modifier.fillMaxSize()
                    ) {
                        // ACTIVITY Фаза 6: в панельном режиме Архив n0de
                        // раньше был НЕДОСТУПЕН — переключатель жил только
                        // в fallback-раскладке, а `corelib` идёт через панели.
                        // Голоса n0de при этом из чата отфильтрованы (TD-225),
                        // то есть игрок их не видел вообще.
                        if (loreText != null) {
                            SoundButton(
                                onClick = { showLoreArchive.value = !showLoreArchive.value },
                                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                            ) {
                                Text(
                                    if (showLoreArchive.value) "← Вернуться к сцене" else "Прочитать архив n0de",
                                    color = Color(0xFF8FA3B8),
                                    fontSize = 12.sp,
                                )
                            }
                        }

                        val archiveShown = showLoreArchive.value && loreText != null
                        val sceneRich = if (archiveShown) null else resolvedSceneBound
                            ?.takeIf { it.text.isNotBlank() }
                        val sceneText = if (archiveShown) {
                            loreText
                        } else {
                            (sceneRich?.text ?: currentStep?.sceneText)?.takeIf { it.isNotBlank() }
                        }
                        if (sceneText != null) {
                            key(sceneText) {
                                TerminalStream(
                                    activityId = activity.id,
                                    currentDay = currentDay,
                                    stepId = currentStep?.id,
                                    ambientText = null,
                                    sceneText = sceneText,
                                    voiceText = null,
                                    systemText = null,
                                    sceneRich = sceneRich,
                                )
                            }
                        } else {
                            Text("Ожидание данных...", color = Color.Gray, fontSize = 14.sp)
                        }
                    }

                    org.oncraft.activity.model.PanelType.STATS -> Column(
                        modifier = Modifier.fillMaxSize()
                    ) {
                        if (statConfig != null) {
                            QuestStatsBar(
                                active = active,
                                statConfig = statConfig,
                                currentDay = currentDay,
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            Text("Статы недоступны", color = Color.Gray, fontSize = 13.sp)
                        }
                    }

                    org.oncraft.activity.model.PanelType.INVENTORY -> QuestInventoryPanel(
                        active = active,
                        panel = panel,
                    )

                    // Встраивание живого SystemMapView — отдельная задача: ему
                    // нужна сессия, камера и рендер кораблей. Пока — честная
                    // заглушка, а не пустой экран без объяснения.
                    org.oncraft.activity.model.PanelType.MAP -> Text(
                        "Карта системы — в разработке",
                        color = Color(0xFF5C7C9E),
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                    )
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
            // TD-172-fix: здесь НЕТ verticalScroll. Скролл живёт внутри
            // TerminalStream — два вложенных вертикальных скролла дают
            // "infinite maximum height constraints" и роняют экран.
            Column(
                modifier = Modifier
                    .weight(0.65f)
                    .fillMaxHeight()
                    .background(Color(0xFF0D111A), RoundedCornerShape(8.dp))
                    .border(1.dp, Color(0xFF3E5063), RoundedCornerShape(8.dp))
                    .padding(24.dp)
            ) {
                // ACTIVITY Фаза 5 (TD-237, пункт 14): стадия и цель.
                //
                // Выше сцены, а не в HUD: цель относится к текущему шагу
                // и читается вместе с текстом. `null` objective — блока нет,
                // чтобы старые квесты не получили пустую строку.
                QuestStageBanner(stage = active?.stage)
                StepObjectiveLine(objective = currentStep?.objective)
                // TD-172: терминал — ПОТОК блоков.
                // Внутри дня блоки копятся снизу вверх: новая сцена и новые голоса
                // добавляются, старые уезжают выше и остаются видимыми.
                // При смене ДНЯ весь день уезжает вверх и исчезает (fadeOut),
                // а новый день начинается с чистого листа.
                //
                // Ключевой инвариант: блок с одинаковым id НЕ добавляется дважды.
                // Именно поэтому память по "уже показано" живёт в remember(currentDay).

                // 1. Амбиент — один на весь день, попадает в поток первым.
                val ambientPool = activity?.ambientEvents?.get(currentStep?.phase?.name) ?: emptyList()
                val ambientText = if (ambientPool.isEmpty()) null else {
                    val idx = Math.abs((playerId.hashCode() + currentDay * 17)) % ambientPool.size
                    "> ${ambientPool[idx]}"
                }

                // 2. Сцена (variant-строка по флагам приоритетнее Step.sceneText).
                // TD-231: если открыт Архив голосов — он ЗАМЕНЯЕТ сцену.
                // loreText вычисляется всегда (см. выше), здесь только выбор источника.
                val sceneRich = if (showLoreArchive.value) null else resolvedSceneBound
                val sceneText = if (showLoreArchive.value) {
                    loreText
                } else {
                    (sceneRich?.text ?: currentStep?.sceneText)?.takeIf { it.isNotBlank() }
                }

                // 3. Голоса n0de и compiler БОЛЬШЕ НЕ ИДУТ в терминал (TD-225).
                //
                // Раньше каждое утро в ленту падал блок «n0de: ...» — игрок не просил
                // этих реплик и не знал, кто это. Теперь всё это живёт в Архиве
                // n0de, над сценой: переключатель СЦЕНА / АРХИВ.
                val voiceText: String? = null

                // 4. Системное сообщение о результате сна (TD-134).
                // TD-219: ролл NO_SLEEP срабатывает на ВЕЧЕРНЕМ шаге и переносит
                // игрока на шаг сна. Раньше результат показывался только на
                // NIGHT_LORE (после «Проснуться») — игрок видел его уже после
                // того, как надо было нажать кнопку. Теперь и SLEEP тоже.
                val sleepPhases = setOf(StepPhase.SLEEP, StepPhase.NIGHT_LORE)
                val systemText = if (currentStep?.phase in sleepPhases && !showLoreArchive.value) {
                    when {
                        active?.questStats?.get("sleep_failed") == 1 ->
                            "[system] Ролл провален (стабильность ниже порога). Ты уснул на 4 часа. Второе действие пропущено, выгорание не выросло."
                        (active?.questStats?.get("no_sleep_nights") ?: 0) >= 3 ->
                            "[system] Четвёртая ночь без сна. Выгорание достигло предела."
                        active?.questStats?.get("can_do_evening") == 1 ->
                            "[system] Ролл успешен. Ночь без сна засчитана: +25🔥, вечернее действие доступно."
                        else -> null
                    }
                } else null

                // TD-232: key() форсирует пересоздание TerminalStream при смене контента.
                // Без этого анимация печатной машинки не перезапускается при открытии
                // вкладки «АРХИВ» — старый текст остаётся, новый не печатается.
                // Защита от null: если sceneText null/blank — показываем заглушку.
                if (!sceneText.isNullOrBlank()) {
                    key(sceneText) {
                        TerminalStream(
                            activityId = activity.id,
                            currentDay = currentDay,
                            stepId = currentStep?.id,
                            ambientText = ambientText,
                            sceneText = sceneText,
                            voiceText = voiceText,
                            systemText = systemText,
                            sceneRich = sceneRich,
                        )
                    }
                } else {
                    Text("Ожидание данных...", color = Color.Gray, fontSize = 14.sp)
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
                    // TD-200: лог — единый список сообщений (игрок / боты / система).
                    // Голоса n0de/компилятора идут в терминал — они не NARRATOR? нет:
                    // они NARRATOR и фильтруются рендером.
                    chatMessages = active?.chatLog ?: emptyList(),
                    modifier = Modifier.weight(1f),
                    onSendMessage = onSendChatMessage,
                    // TD-169: фраза от движка ещё НЕ в логе — ChatInputBar
                    // сначала её набирает, потом зовёт onPhraseTyped.
                    pendingPlayerPhrase = pendingPhrase,
                    onPhraseTyped = { onPendingPhraseTyped() },
                    botMessageDelayMs = botMessageDelayMs,
                )
            }
        }

        // ═══════════════════════════════════════════
        // НИЖНЯЯ ЧАСТЬ (Пространство·время + Действия + Статы)
        // ═══════════════════════════════════════════
        // ACTIVITY Фаза 6: разделение зон.
        // Перемещения живут в левой колонке, разговоры и предметы — в центре.
        // Вычисляется ЗДЕСЬ, а не внутри колонок: оба списка и блокировка
        // нужны двум зонам одновременно.
        val isActionRequiredPhase = currentStep?.id?.contains("_sleep") == true ||
                                    currentStep?.id?.contains("_evening") == true ||
                                    currentStep?.id?.contains("_night") == true ||
                                    currentStep?.phase == StepPhase.SLEEP ||
                                    currentStep?.phase == StepPhase.EVENING ||
                                    currentStep?.phase == StepPhase.NIGHT_LORE
        val mustDoSocial = isActionRequiredPhase && !isSocialUsedToday
        val spatialChoices = currentStep?.choices?.filter { it.isSpatial }.orEmpty()
        val actionChoices = currentStep?.choices?.filterNot { it.isSpatial }.orEmpty()

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(420.dp) // Увеличили высоту, чтобы ничего не обрезалось
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // ЛЕВО: ПРОСТРАНСТВО И ВРЕМЯ (35%)
            // Зона «где я и сколько сейчас»: перемещение между локациями
            // и кнопки времени (вечер, завершить день). Взаимодействия
            // с NPC и предметами живут в центральной зоне — иначе игрок
            // ищет разговор там же, где «подождать».
            Column(
                modifier = Modifier
                    .weight(0.35f)
                    .fillMaxHeight()
                    .background(Color(0xFF0D111A), RoundedCornerShape(8.dp)) // Добавили фон
                    .border(1.dp, Color(0xFF3E5063), RoundedCornerShape(8.dp)) // Добавили рамку
                    .padding(12.dp)
                    // Убрали verticalScroll, чтобы не ломать лэйаут
            ) {
                Text("ПРОСТРАНСТВО · ВРЕМЯ", color = Color.Gray, fontSize = 12.sp, modifier = Modifier.padding(bottom = 8.dp))
                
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


                if (mustDoSocial) {
                    Text(
                        text = "⚠️ Сначала сделайте социальное действие (даже если это «Молчать»)",
                        color = Color(0xFFFFB74D),
                        fontSize = 12.sp,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }

                // ACTIVITY Фаза 6: в левую зону идут только перемещения.
                // TD-195: choice с isSocial = true живут в панели СОЦИАЛЬНОЕ,
                // а не в списке действий — иначе игрок видит их дважды.
                spatialChoices.filter { !it.isSocial }.forEach { choice ->
                    val isSleep = currentStep?.phase == StepPhase.SLEEP ||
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
                        // Цвета — из палитры (фиолетовые). Раньше здесь стояли
                        // дефолты Material, то есть голубой primary.
                    ) {
                        // ACTIVITY Фаза 6: плейсхолдеры в подписи кнопки.
                        // Тот же контекст, что у сцены: {day} и {credits}
                        // в кнопке должны показывать актуальное значение.
                        Text(
                            text = PlaceholderRenderer.render(label, placeholderContext),
                            color = if (isDisabled) Color.Gray else Color.White,
                        )
                    }
                }

                // Архив — только после обучения (d0_prologue, d0_rules)
                val isTutorial = currentStep?.id in setOf("d0_prologue", "d0_rules")
                if (!isTutorial) {
                    SoundButton(
                        onClick = { showLoreArchive.value = !showLoreArchive.value },
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    ) {
                        Text(if (showLoreArchive.value) "← Вернуться к сцене" else "Прочитать архив n0de")
                    }
                }

            }

            // ЦЕНТР: ДЕЙСТВИЯ (35%)
            // Зона взаимодействий: разговоры с NPC, взаимодействие
            // с предметами, а в кооп-игре — с другими игроками.
            Column(
                modifier = Modifier
                    .weight(0.35f)
                    .fillMaxHeight()
                    .background(Color(0xFF0D111A), RoundedCornerShape(8.dp)) // Добавили фон
                    .border(1.dp, Color(0xFF3E5063), RoundedCornerShape(8.dp)) // Добавили рамку
                    .padding(12.dp)
            ) {
                if (socialConfig != null && currentStep?.id != "d0_prologue") {
                    ActionsPanel(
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
                    // TD-195/196: квест без socialConfigId — в панели показываем
                    // сценовые choice с isSocial = true. Счётчик «N/M» показывает
                    // сколько действий дня уже потрачено.
                    Text("СОЦИАЛЬНОЕ", color = Color(0xFF90A4AE), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    val sceneSocial = currentStep?.choices?.filter { it.isSocial }.orEmpty()
                    if (sceneSocial.isEmpty()) {
                        Text("(нет действий в этой сцене)", color = Color.DarkGray, fontSize = 13.sp)
                    } else if (isSocialUsedToday) {
                        Text(
                            "✓ использовано сегодня ${socialProgress}",
                            color = Color(0xFF81C784), fontSize = 12.sp,
                        )
                    } else {
                        if (socialProgress.isNotEmpty()) {
                            Text(socialProgress, color = Color(0xFF90A4AE), fontSize = 11.sp)
                            Spacer(Modifier.height(6.dp))
                        }
                        sceneSocial.forEach { choice ->
                            SoundButton(
                                onClick = {
                                    if (!isProcessing.value) {
                                        isProcessing.value = true
                                        onChooseChoice(choice.id)
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp)
                            ) {
                                Text(choice.text, color = Color.White, fontSize = 13.sp)
                            }
                        }
                    }
                }

                // ACTIVITY Фаза 5: мини-игра шага. Экран рисуется в зоне
                // действий, а не в терминале: это взаимодействие, не описание
                // мира. `onCompleteMinigame` — тот же путь, что у выбора:
                // исход уходит в движок и продвигает шаг.
                val gameRef = currentStep?.minigame
                if (gameRef != null && MinigameSession.isKnown(gameRef)) {
                    val bomberConfig = remember(gameRef.configId) {
                        MinigameConfigLoader.bomber(gameRef.configId)
                    }
                    if (bomberConfig != null) {
                        BomberScreen(
                            config = bomberConfig,
                            activityId = activity.id,
                            stepId = currentStep?.id ?: "?",
                            onFinished = onCompleteMinigame,
                            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                        )
                    } else {
                        Text(
                            "Мини-игра '${gameRef.gameId}' не загружена",
                            color = Color(0xFFFFB74D),
                            fontSize = 12.sp,
                        )
                    }
                }

                currentStep?.input?.let { inputSpec ->
                    QuestInputBar(spec = inputSpec, onSubmit = onSubmitInput)
                }

                // ACTIVITY Фаза 6: остальные выборы — разговоры, предметы,
                // финалы — живут здесь, рядом с социальной панелью.
                // Без этого блока после разделения они бы ИСЧЕЗЛИ с экрана:
                // левая зона теперь рисует только `isSpatial`.
                if (actionChoices.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text("ВЫБОР", color = Color.Gray, fontSize = 11.sp)
                    actionChoices.forEach { choice ->
                        val enabled = !mustDoSocial
                        SoundButton(
                            onClick = {
                                if (!isProcessing.value && enabled) {
                                    isProcessing.value = true
                                    onChooseChoice(choice.id)
                                }
                            },
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        ) {
                            Text(
                                text = PlaceholderRenderer.render(choice.text, placeholderContext),
                                color = if (enabled) Color.White else Color.Gray,
                            )
                        }
                    }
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
                // ACTIVITY Фаза 4b: переключатель ЛИЧНОЕ/ОБЩЕЕ.
                // В соло переключателя нет — `GroupPanel` сам его скрывает.
                org.oncraft.ui.desktop.world.GroupPanel(
                    group = playerGroup,
                    personal = {
                        if (statConfig != null) {
                            QuestStatsBar(
                                active = active,
                                statConfig = statConfig,
                                currentDay = currentDay,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    },
                )
            }
        }
    }
}

@Composable
internal fun QuestInputBar(
    spec: InputSpec,
    onSubmit: (String) -> Unit,
) {
    var raw by remember(spec) { mutableStateOf("") }
    val normalized = spec.normalize(raw)
    Column(Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = raw,
            onValueChange = { raw = it },
            label = { Text(spec.prompt) },
            keyboardOptions = KeyboardOptions(
                keyboardType = if (spec.numeric) KeyboardType.Number else KeyboardType.Text,
            ),
            modifier = Modifier.fillMaxWidth().testTag("questInput"),
        )
        if (spec.numeric && normalized == null) {
            Text("Введите число")
        }
        SoundButton(
            onClick = { normalized?.let(onSubmit) },
            enabled = normalized != null,
            modifier = Modifier.testTag("questInputSubmit"),
        ) {
            Text("Ввод")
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
    TypewriterAnnotatedText(
        text = androidx.compose.ui.text.AnnotatedString(text),
        blockId = blockId,
        color = color,
        fontSize = fontSize,
        modifier = modifier,
    )
}

/**
 * ACTIVITY Фаза 6: то же, но с подсветкой подставленных значений.
 *
 * Печать идёт по **плоскому** тексту: `AnnotatedString` режется
 * по длине, стили диапазонов при этом сохраняются. Иначе счётчик
 * символов сбивался бы на границе фрагмента.
 *
 * Стили применяются **после** нарезки: `AnnotatedString.subSequence`
 * отдаёт диапазон вместе с его разметкой.
 */
@Composable
fun TypewriterAnnotatedText(
    text: androidx.compose.ui.text.AnnotatedString,
    blockId: String,
    color: Color,
    fontSize: androidx.compose.ui.unit.TextUnit,
    modifier: Modifier = Modifier
) {
    val full = remember(text) { text.text }
    val displayedLength = remember { mutableStateOf(0) }
    val playedBlocks = remember { mutableStateOf<Set<String>>(emptySet()) }

    LaunchedEffect(full, blockId) {
        if (full.isEmpty()) return@LaunchedEffect

        if (blockId in playedBlocks.value) {
            displayedLength.value = full.length
            return@LaunchedEffect
        }

        playedBlocks.value = playedBlocks.value + blockId
        displayedLength.value = 0
        for (i in full.indices) {
            displayedLength.value = i + 1
            kotlinx.coroutines.delay(20)
        }
    }

    val visible = remember(text, displayedLength.value) {
        if (displayedLength.value >= full.length) text
        else text.subSequence(0, displayedLength.value.coerceIn(0, full.length))
    }

    Text(
        text = visible,
        color = color,
        fontSize = fontSize,
        // TD-168: плотный межстрочный интервал.
        lineHeight = fontSize * 1.15f,
        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
        modifier = modifier
    )
}

/**
 * TD-171: один блок терминала.
 *
 * В отличие от TypewriterText, здесь блок живёт по своему [blockId] и умеет:
 *  - появиться с анимацией (fadeIn + slideIn), если раньше его не было;
 *  - сменить текст с коротким fade, если blockId тот же (например, сцена дня);
 *  - исчезнуть (fadeOut), когда текст стал null.
 *
 * Так весь терминал больше не перепечатывается одной простынёй:
 * амбиент остаётся на месте, пока меняются сцена и голоса.
 */
@Composable
fun TerminalBlock(
    blockId: String,
    text: String?,
    color: Color,
    fontSize: androidx.compose.ui.unit.TextUnit,
) {
    AnimatedVisibility(
        visible = text != null,
        enter = fadeIn(animationSpec = tween(220)) +
            slideInVertically(animationSpec = tween(220)) { it / 3 },
        exit = fadeOut(animationSpec = tween(160)) +
            shrinkVertically(animationSpec = tween(160)),
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
            if (text != null) {
                key(blockId) {
                    // Смена blockId = новый блок = новая печать.
                    TypewriterText(
                        text = text,
                        blockId = blockId,
                        color = color,
                        fontSize = fontSize,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

/**
 * TD-172: поток блоков терминала.
 *
 * Внутри дня блоки КОПЯТСЯ: новая сцена/голоса добавляются вниз,
 * старые остаются выше и не исчезают.
 * При смене дня — весь день уезжает вверх и растворяется.
 *
 * Реализация: два списка в состоянии.
 *  - [blocks] — то, что видно сейчас (в порядке добавления);
 *  - предыдущий день хранится отдельно и живёт ровно на время exit-анимации.
 *
 * Ключевое: одинаковый id не добавляется дважды — именно поэтому
 * возврат на тот же шаг не дублирует блок.
 */
@Composable
fun TerminalStream(
    activityId: String,
    currentDay: Int,
    stepId: String?,
    ambientText: String?,
    sceneText: String?,
    voiceText: String?,
    systemText: String?,
    /** Раскрашенный вариант [sceneText]; `null` — рисуем как обычную строку. */
    sceneRich: androidx.compose.ui.text.AnnotatedString? = null,
) {
    // Блоки текущего дня — в порядке появления.
    // TD-179: remember БЕЗ currentDay — иначе при смене дня список
    // пересоздаётся МГНОВЕННО, и LaunchedEffect(currentDay) видит уже
    // пустой blocks.value. Именно поэтому не было анимации ухода:
    // в leaving копировался пустой список.
    val blocks = remember { mutableStateOf<List<TerminalEntry>>(emptyList()) }
    // TD-173: id уже показанных блоков — защита от двойного добавления.
    val seenIds = remember { mutableStateOf<Set<String>>(emptySet()) }
    // Блоки прошлого дня, которые прямо сейчас доигрывают exit-анимацию.
    val leaving = remember { mutableStateOf<List<TerminalEntry>>(emptyList()) }
    val leavingVisible = remember { mutableStateOf(false) }

    // Следим за сменой дня: СТАРЫЕ блоки отправляем в «уезжающий» список.
    val lastDay = remember { mutableStateOf(currentDay) }
    LaunchedEffect(currentDay) {
        if (currentDay != lastDay.value) {
            leaving.value = blocks.value      // здесь ещё старые блоки
            leavingVisible.value = true
            lastDay.value = currentDay
            blocks.value = emptyList()
            seenIds.value = emptySet()
        }
    }

    // TD-226: при смене ШАГА внутри дня — прокрутить к новому блоку.
    // Иначе на длинных текстах (d0_rules, 1800+ символов) новый блок уходит
    // за нижний край, и игрок видит только предыдущий.
    val scrollState = rememberScrollState()
    val lastStep = remember { mutableStateOf(stepId) }
    LaunchedEffect(stepId) {
        if (stepId != lastStep.value) {
            lastStep.value = stepId
            delay(80)
            scrollState.scrollTo(scrollState.maxValue)
        }
    }

    // Какие блоки относятся к текущему шагу.
    val newEntries = buildList {
        if (ambientText != null) add(TerminalEntry("$currentDay:ambient", ambientText, Color(0xFF8FA3B8), 15.sp))
        if (sceneText != null) add(
            TerminalEntry(
                "$currentDay:${stepId ?: "?"}:scene",
                sceneText,
                Color.White,
                16.sp,
                rich = sceneRich,
            )
        )
        if (voiceText != null) add(TerminalEntry("$currentDay:${stepId ?: "?"}:voices", voiceText, Color(0xFFB0C4DE), 15.sp))
        if (systemText != null) add(TerminalEntry("$currentDay:${stepId ?: "?"}:system", systemText, Color(0xFFFFB74D), 14.sp))
    }

    // TD-177: блоки добавляются ОЧЕРЕДЬЮ, по одному.
    //
    // Раньше все новые блоки шага вставлялись одним списком. Если их приходило
    // два и больше (сцена + голоса), они появлялись одновременно — игрок
    // не успевал их прочитать, а скролл недокручивал до низа.
    //
    // Теперь newEntries складывается в очередь, и появившийся блок ждёт,
    // пока предыдущий допечатается (грубая оценка: см. PRINT_MS_PER_CHAR).
    val pending = remember { mutableStateOf<List<TerminalEntry>>(emptyList()) }
    // TD-179: флаг «идёт печать» — по нему крутится автоскролл.
    // Раньше скролл был привязан к pending.size, и при каждом
    // изменении очереди эффект перезапускался и обрывался.
    val isPrinting = remember { mutableStateOf(false) }

    // TD-230: при смене ШАГА внутри дня старые блоки уезжают вверх,
    // а не остаются кучей. Раньше терминал копил весь день, и на шагах с
    // большим текстом (d0_rules — 2943 символа) новый блок оказывался
    // за нижним краем: игрок видел предыдущий шаг и думал, что «обучение
    // не появилось».
    //
    // Дни по-прежнему анимируются (leaving выше), шаги внутри дня просто
    // заменяют содержимое.
    val lastShownStep = remember { mutableStateOf(stepId) }
    if (stepId != lastShownStep.value) {
        lastShownStep.value = stepId
        blocks.value = emptyList()
        seenIds.value = emptySet()
        pending.value = emptyList()
    }

    LaunchedEffect(currentDay, stepId, ambientText, sceneText, voiceText, systemText) {
        val fresh = newEntries.filter { entry ->
            entry.id !in seenIds.value && blocks.value.none { it.text == entry.text }
        }
        if (fresh.isNotEmpty()) {
            seenIds.value = seenIds.value + fresh.map { it.id }
            pending.value = pending.value + fresh
        }
    }

    // Разбираем очередь — по одному блоку за раз.
    // TD-180: флаг поднимаем СИНХРОННО до первого delay, а не в начале
    // корутины — иначе LaunchedEffect(pending.value) не успевает запуститься,
    // и автоскролл видит isPrinting = false в первый кадр («застревает»).
    // Разбираем очередь — по одному блоку за раз.
    //
    // TD-223: эффект привязан к `pending.value`, поэтому он ПЕРЕЗАПУСКАЛСЯ
    // при каждом добавлении в очередь. `delay(printMs)` обрывался на середине,
    // и блок либо не появлялся вовсе, либо появлялся без анимации.
    //
    // Теперь эффект живёт ровно столько, сколько очередь непуста,
    // и после `delay` сам забирает следующий — без перезапусков.
    LaunchedEffect(Unit) {
        while (true) {
            if (pending.value.isEmpty()) {
                isPrinting.value = false
                kotlinx.coroutines.delay(50)
                continue
            }
            isPrinting.value = true
            val next = pending.value.first()
            pending.value = pending.value.drop(1)
            blocks.value = blocks.value + next
            val printMs = (next.text.length * 20L).coerceIn(350L, 2600L)
            kotlinx.coroutines.delay(printMs)
        }
    }

    // TD-180: скролл привязан к РЕАЛЬНОМУ низу, а не к таймеру.
    //
    // Главная причина «застревает»: maxValue обновляется НЕСКОЛЬКО КАДРОВ
    // после добавления блока и после каждого напечатанного символа.
    // Опрос раз в 50 мс просто проскакивал моменты, когда лента успевала
    // вырасти между двумя проверками.
    //
    // Теперь: scrollTo вызывается на КАЖДОМ кадре, пока идёт печать.
    // Это дёшево (scrollTo идемпотентен, если уже внизу) и не проскакивает.
    LaunchedEffect(Unit) {
        snapshotFlow { isPrinting.value || leavingVisible.value }
            .collectLatest { active ->
                if (!active) return@collectLatest
                while (isActive) {
                    scrollState.scrollTo(scrollState.maxValue)
                    withFrameNanos { }
                }
            }
    }

    // TD-176: никаких появления-анимаций у блоков.
    // Блоки просто живут в Column и сдвигаются вверх при добавлении нового —
    // новый блок появляется снизу и печатается машинкой. Это и даёт
    // ощущение «новые сообщения прилетают снизу».
    // Удаление дня по-прежнему анимировано — оно редкое и должно быть заметным.
    Box(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(scrollState)
                .padding(end = 12.dp),
        ) {
            // 1. Уезжающий прошлый день — «стирается» по буквам сверху.
            // TD-181: каскад 90 мс на блок — блоки исчезают по очереди, а не одновременно.
            leaving.value.forEachIndexed { index, entry ->
                TerminalEntryView(
                    activityId = activityId,
                    // TD-190: у уходящего блока ДОЛЖЕН быть другой ключ композиции.
                    // Иначе Compose переиспользует слот от живого блока с тем же id,
                    // cursor уже 0 — и пузырь стоит пустым вместо того, чтобы стираться.
                    entry = entry.copy(id = "leaving:${entry.id}"),
                    dimmed = true,
                    animate = false,
                    erasing = true,
                    eraseDelayMs = index * 90L,
                )
            }

            // 2. Блоки текущего дня — старые выше и приглушённые, последний — ЯРКИЙ.
            // TD-186: shiftKey = «сколько уходящих блоков осталось наверху».
            // Пока хотя бы один уезжает, новые всплывают — и не прыгают, когда
            // оно в конце совсем исчезает из раскладки.
            val leavingCount = leaving.value.size
            blocks.value.forEachIndexed { index, entry ->
                val isLast = index == blocks.value.lastIndex
                key(entry.id) {
                    RiseWhenShifted(shiftKey = leavingCount + index) {
                        TerminalEntryView(
                            activityId = activityId,
                            entry = entry,
                            dimmed = !isLast,
                            animate = isLast,
                        )
                    }
                }
            }
        }
        // Ползунок скролла — видимый, тёмная тема
        VerticalScrollbar(
            adapter = rememberScrollbarAdapter(scrollState),
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .padding(vertical = 4.dp),
            style = ScrollbarStyle(
                minimalHeight = 24.dp,
                thickness = 6.dp,
                shape = RoundedCornerShape(3.dp),
                hoverDurationMillis = 300,
                unhoverColor = Color(0xFF3E5063),
                hoverColor = Color(0xFF90A4AE)
            )
        )
    }

    // Гасим «уезжающий» список после того, как анимация доиграла.
    // TD-193: три фазы на блок (стирание + пауза 180 + уход 260) плюс каскад.
    // Стирание самого длинного блока ограничено 900 мс сверху —
    // поэтому длина текста больше не участвует в расчёте.
    LaunchedEffect(leaving.value) {
        if (leaving.value.isEmpty()) return@LaunchedEffect
        val blocks = leaving.value
        val cascade = blocks.size * 90L
        val longestErase = blocks.maxOfOrNull { (900L / it.text.length.coerceAtLeast(1)).coerceIn(6L, 16L) * it.text.length }
            ?: 900L
        val perBlock = longestErase.coerceAtMost(900L) + 180L + 260L + 120L
        kotlinx.coroutines.delay(cascade + perBlock)
        leavingVisible.value = false
        leaving.value = emptyList()
    }
}

/**
 * TD-186: блок «всплывает» вверх, когда меняется раскладка.
 *
 * Column не анимирует смещение соседей. Когда сверху исчезают уезжающие
 * блоки, нижние ПРЫГАЮТ на их место — это видно как раз в момент
 * завершения ухода дня.
 *
 * Ключевое: анимация запускается на ЛЮБОЕ изменение shiftKey, включая
 * переход в 0 (когда уходящие блоки убраны из раскладки).
 * Раньше был early-return на 0 — из-за него финальный прыжок оставался.
 */
@Composable
private fun RiseWhenShifted(
    shiftKey: Int,
    content: @Composable () -> Unit,
) {
    val rise = remember { Animatable(0f) }
    val lastKey = remember { mutableIntStateOf(-1) }

    LaunchedEffect(shiftKey) {
        if (lastKey.value == shiftKey) return@LaunchedEffect
        val first = lastKey.value == -1
        lastKey.value = shiftKey
        if (first) return@LaunchedEffect          // первому появлению без дёрганья
        // Старт чуть ниже и выезд вверх с замедлением.
        rise.snapTo(16f)
        rise.animateTo(
            targetValue = 0f,
            animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
        )
    }

    Box(modifier = Modifier.offset(y = rise.value.dp)) { content() }
}

/** Один блок терминала.
 *
 * TD-173: оформлен пузырём — фон + левая цветная полоска + скруглённые углы.
 * Последний блok (свежий) — яркий, старые — приглушённые.
 */
@Composable
private fun TerminalEntryView(
    activityId: String,
    entry: TerminalEntry,
    dimmed: Boolean,
    animate: Boolean,
    erasing: Boolean = false,
    eraseDelayMs: Long = 0L,
) {
    // TD-188: единый курсор вместо трёх независимых эффектов.
    //
    // Раньше было три LaunchedEffect (въезд, печать, стирание), и они
    // конфликтовали: печать могла затереть стирание, стирание — не найти
    // текста, а пересчёт длины до цикла давал рывки.
    //
    // Теперь ОДНА переменная cursor (0..text.length) и ОДИН цикл:
    //  - печать: cursor растёт до конца текста;
    //  - уход: cursor сразу идёт НАЗАД с текущей позиции — символы
    //    возвращаются, как отменённый ввод, а блок одновременно улетает вверх.
    // TD-188: единый курсор вместо трёх независимых эффектов.
    // TD-191: стартовое значение зависит от режима:
    //  - живой блок — 0, чтобы печатался машинкой;
    //  - уходящий — полный текст СРАЗУ, иначе первый кадр будет пустым пузырём.
    val cursor = remember(entry.id) {
        mutableIntStateOf(if (erasing) entry.text.length else 0)
    }
    // TD-190: если Compose отдал слот живому блоку с тем же id,
    // курсор мог оказаться пустым — добираем при переходе в erasing.
    LaunchedEffect(erasing) {
        if (erasing && cursor.intValue == 0) cursor.intValue = entry.text.length
    }
    // 0..1 — насколько блок «уехал вверх и растворился» при уходе дня.
    val lift = remember(entry.id) { mutableStateOf(0f) }
    // 1 → 0 — «въезд» блока снизу с замедлением.
    val enter = remember(entry.id) { mutableStateOf(1f) }

    // Въезд — отдельным коротким эффектом: он не зависит от текста.
    LaunchedEffect(entry.id) {
        val steps = 16
        repeat(steps) { i ->
            val t = (i + 1).toFloat() / steps
            enter.value = 1f - (1f - (1f - t) * (1f - t) * (1f - t))
            kotlinx.coroutines.delay(16)
        }
        enter.value = 0f
    }

    // Печать и стирание — ОДИН цикл на курсоре.
    LaunchedEffect(entry.id, erasing) {
        if (erasing) {
            // Каскад: блоки начинают стираться по очереди.
            if (eraseDelayMs > 0) kotlinx.coroutines.delay(eraseDelayMs)

            // TD-193: три ФАЗЫ вместо одновременного стирания и подъёма.
            //
            // Фаза 1 — СТИРАНИЕ (блок стоит на месте, lift = 0).
            //   Скорость фиксированная: 900 мс на блок, но не быстрее 6 мс
            //   и не медленнее 16 мс на символ.
            // Фаза 2 — ПАУЗА: пустой пузырь висит чуть-чуть, чтобы глаз успел
            //   заметить, что текст кончился.
            // Фаза 3 — УХОД: блок улетает вверх и растворяется.
            if (cursor.intValue == 0) cursor.intValue = entry.text.length
            val startLen = cursor.intValue

            if (startLen > 0) {
                val perChar = (900L / startLen).coerceIn(6L, 16L)
                while (cursor.intValue > 0) {
                    cursor.intValue--
                    kotlinx.coroutines.delay(perChar)
                }
            }

            // Фаза 2: пауза на пустом пузыре.
            kotlinx.coroutines.delay(180)

            // Фаза 3: уход вверх. 16 шагов по 16 мс = ~260 мс.
            val steps = 16
            repeat(steps) {
                lift.value = (lift.value + 1f / steps).coerceAtMost(1f)
                kotlinx.coroutines.delay(16)
            }
            lift.value = 1f
        } else {
            // Обычная печать по 18 мс на символ.
            val full = entry.text.length
            while (cursor.intValue < full) {
                cursor.intValue++
                kotlinx.coroutines.delay(18)
            }
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 10.dp)
            // TD-182: блок УЕЗЖАЕТ ВВЕРХ и растворяется при уходе дня —
            // как воздушный шарик. lift идёт 0..1.
            // TD-183: плюс въезд снизу с разгоном для нового блока (enter 1→0).
            .offset(y = (-lift.value * 120 + enter.value * 40).dp)
            .graphicsLayer { alpha = (1f - lift.value) * (1f - enter.value * 0.7f) }
            .background(
                color = Color(0xFF121A26),
                shape = RoundedCornerShape(6.dp),
            )
            .border(
                width = 1.dp,
                color = if (dimmed) Color(0xFF232F40) else Color(0xFF2F4A66),
                shape = RoundedCornerShape(6.dp),
            )
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(
                    color = if (dimmed) entry.color.copy(alpha = 0.35f) else entry.color,
                    shape = RoundedCornerShape(topStart = 6.dp, bottomStart = 6.dp),
                )
        )
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            // TD-182: высота блока РЕЗЕРВИРУЕТСЯ полным текстом сразу,
            // а печатная машинка рисуется поверх. Раньше пузырь рос посимвольно,
            // из-за чего maxValue уезжал и автоскролл не докручивал.
            Box {
                Text(
                    text = entry.text,
                    color = Color.Transparent,
                    fontSize = entry.fontSize,
                    lineHeight = entry.fontSize * 1.15f,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    // ACTIVITY Фаза 6: если у блока есть разметка — печатаем её.
                    // `subSequence` режет `AnnotatedString` вместе со стилями,
                    // поэтому подсветка не слетает на середине печати.
                    text = entry.rich
                        ?.subSequence(0, cursor.intValue.coerceAtMost(entry.text.length))
                        ?: androidx.compose.ui.text.AnnotatedString(entry.text.take(cursor.intValue)),
                    color = if (dimmed) entry.color.copy(alpha = 0.55f) else entry.color,
                    fontSize = entry.fontSize,
                    lineHeight = entry.fontSize * 1.15f,
                    fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** Строка потока терминала. */
data class TerminalEntry(
    val id: String,
    val text: String,
    val color: Color,
    val fontSize: androidx.compose.ui.unit.TextUnit,
    /**
     * ACTIVITY Фаза 6: размеченный вариант текста, если в нём были
     * плейсхолдеры. `null` — обычная строка, рисуется как раньше.
     *
     * Текст хранится дважды намеренно: `text` нужен для сравнения
     * при добавлении блоков (`it.text == entry.text`, :906) и для
     * `blockId`. Переводить всё на `AnnotatedString` значило бы менять
     * ещё и ключи дедупликации — риск без пользы.
     */
    val rich: androidx.compose.ui.text.AnnotatedString? = null,
)

/**
 * TD-200: мессенджер-чат на структурах, без парсинга строк.
 *
 * Направления пузырей (§4.0):
 *   PLAYER   — СПРАВА (это «я»)
 *   BOT      — СЛЕВА
 *   SYSTEM   — по центру
 *   NARRATOR — в чат не идёт (говорит в терминале)
 */
@Composable
fun ChatLog(
    chatMessages: List<ChatMessage>,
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
    // TD-213: задержка реплик бота (мс).
    botMessageDelayMs: Long = 1500,
) {
    val listState = rememberLazyListState()
    val isTyping = remember { mutableStateOf(false) }

    // TD-175/200: окно последних сообщений — обрезка по СООБЩЕНИЯМ.
    val windowSize = 40
    val windowedFinal = chatMessages.takeLast(windowSize)
    // TD-209: БЕЗ МОРГАНИЯ.
    //
    // Прошлая версия при каждом новом сообщении уменьшала `shown` на 1,
    // чтобы «скрыть» его до окончания анимации. Это вызывало мерцание:
    // список то укорачивался, то растягивался каждый кадр.
    //
    // TD-210: ПОРЯДОК «печатает → сообщение».
    //
    // Было: список всегда полный, а индикатор добавлялся ПОД последним
    // сообщением — поэтому бот сначала «отправлял» и только потом «печатал».
    //
    // Стало: последнее сообщение бота СКРЫТО, пока идёт пауза.
    // Скрываем не урезанием списка (это давало мерцание), а фильтром
    // последнего индекса: список той же длины, просто последний элемент
    // не рендерится, пока isTyping = true.
    val targetSize = windowedFinal.size

    // Новый индекс — тот, чьё появление сейчас «проигрывается».
    val lastSeenSize = remember { mutableIntStateOf(targetSize) }
    val revealingIndex = remember { mutableIntStateOf(-1) }

    // TD-222: БЕЗ МЕРЦАНИЯ.
    //
    // Раньше этот `if` стоял прямо в теле композабла и срабатывал на каждой
    // рекомпозиции, перезапуская LaunchedEffect(revealingIndex):
    // индикатор «печатает…» и скрытие пузыря начинали delay(1500) заново.
    // Отсюда мигание — раз в кадр.
    //
    // Теперь инкремент живёт в эффекте, ключ которого — РАЗМЕР списка,
    // то есть меняется только при реальном добавлении сообщения.
    LaunchedEffect(targetSize) {
        if (targetSize > lastSeenSize.intValue) {
            revealingIndex.intValue = targetSize - 1
        } else if (targetSize < lastSeenSize.intValue) {
            revealingIndex.intValue = -1
        }
        lastSeenSize.intValue = targetSize
    }

    // Индекс, который ещё не показан (бот «печатает»).
    val hiddenIndex = remember { mutableIntStateOf(-1) }

    LaunchedEffect(revealingIndex.intValue) {
        val idx = revealingIndex.intValue
        if (idx < 0) return@LaunchedEffect
        val msg = windowedFinal.getOrNull(idx) ?: return@LaunchedEffect
        if (msg.author == ChatAuthor.BOT) {
            // Скрываем сообщение ДО паузы и показываем индикатор.
            hiddenIndex.intValue = idx
            isTyping.value = true
            kotlinx.coroutines.delay(botMessageDelayMs)
            isTyping.value = false
            // Индикатор убирается — теперь появляется само сообщение.
            hiddenIndex.intValue = -1
            try { AudioEngine.play("audio/ui/Bubble_Paff.mp3") } catch (e: Exception) {}
        } else {
            try { AudioEngine.play("audio/ui/Bubble_Outburst.mp3") } catch (e: Exception) {}
        }
        listState.animateScrollToItem((targetSize - 1).coerceAtLeast(0))
    }

    // TD-219: звук МОЕГО сообщения.
    //
    // Фраза игрока и ответ бота приходят ОДНОЙ записью (flushPendingChat).
    // revealingIndex в этом случае указывает на бота — и Bubble_Outburst
    // для игрора не играл никогда. Теперь отдельно отслеживаем игрока.
    val lastPlayerIndex = remember { mutableIntStateOf(-1) }
    LaunchedEffect(targetSize) {
        val idx = windowedFinal.indexOfLast { it.author == ChatAuthor.PLAYER }
        if (idx >= 0 && idx != lastPlayerIndex.intValue) {
            lastPlayerIndex.intValue = idx
            try { AudioEngine.play("audio/ui/Bubble_Outburst.mp3") } catch (e: Exception) {}
        }
    }

    if (chatMessages.isEmpty()) {
        // TD-232: Empty State — подсказка для игрока
        Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            Text(
                "Здесь появятся сообщения.\nВыберите социальное действие\n(Помочь / Соврать) или напишите боту.",
                color = Color.Gray,
                fontSize = 12.sp,
                textAlign = TextAlign.Center,
                fontFamily = FontFamily.Monospace
            )
        }
    } else {
        LazyColumn(
            state = listState,
            modifier = modifier.fillMaxSize().padding(horizontal = 4.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(targetSize) { index ->
                val msg = windowedFinal.getOrNull(index) ?: return@items
                // TD-210: пока бот «печатает», само сообщение не рендерится.
                if (index == hiddenIndex.intValue) return@items
                when (msg.author) {
                    ChatAuthor.PLAYER -> PlayerBubble(msg.text)
                    ChatAuthor.BOT -> BotBubble(BotNames.display(msg.senderId), msg.text)
                    ChatAuthor.SYSTEM -> SystemBubble(msg.text)
                    ChatAuthor.NARRATOR -> Unit
                }
            }

            if (isTyping.value) {
                item { TypingIndicator() }
            }
        }
    }

    // TD-175: автоскролл к последнему сообщению.
    // Без него при накоплении сообщений новые оказывались за нижней границей.
    LaunchedEffect(targetSize) {
        if (targetSize > 0) {
            listState.animateScrollToItem(targetSize - 1)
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

/**
 * TD-198: индикатор «печатает...» — показывается, пока бот готовит реплику.
 * Возвращён после того, как был случайно удалён вместе с отключением ботов.
 */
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
    // TD-200 §4.0: система — по центру, узкая плашка.
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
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
    // TD-201: мои сообщения — СЛЕВА, как в Telegram.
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
    // TD-202: «смешные картинки» — текст в [квадратных скобках] рисуем
    // как стикер: без имени говорящего, крупнее, по центру.
    val isSticker = text.startsWith("[") && text.endsWith("]")
    if (isSticker) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            Text(
                text = text.removeSurrounding("[", "]"),
                color = color,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                modifier = Modifier
                    .background(Color(0xFF16202B), RoundedCornerShape(12.dp))
                    .border(1.dp, color.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
        return
    }
    // TD-201: боты — СПРАВА. Мои — слева, собеседники — справа, как в мессенджере.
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

/**
 * Панель инвентаря квеста (ACTIVITY Фаза 4a, пункт 6).
 *
 * ## Почему пока только `questStats`
 *
 * Значения хранятся в `questStats["inventory.<itemId>"]` — так их читает
 * `QuestInventory` из `:activity-model`. Полный UI с переносом предметов —
 * отдельная задача: она требует выбора источника (`quest`/`ship`/`player`)
 * и подтверждённых мутаций, а не только отображения.
 *
 * ## Почему префиксное чтение, а не отдельное поле
 *
 * Инвентарь квеста сериализуется вместе с остальными статами и переживает
 * реплей без миграции (TD-230). Отдельное поле потребовало бы версионирования
 * формата сейва.
 */
@Composable
private fun QuestInventoryPanel(
    active: ActiveActivity?,
    panel: PanelConfig,
) {
    val prefix = "inventory."
    val stats = active?.questStats ?: emptyMap()
    val items = stats
        .filterKeys { it.startsWith(prefix) && (stats[it] ?: 0) > 0 }
        .map { (key, count) -> key.removePrefix(prefix) to count }
        .sortedBy { it.first }

    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = "ИНВЕНТАРЬ · ${panel.source ?: "quest"}",
            color = Color(0xFF5C7C9E),
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        if (items.isEmpty()) {
            Text("Пусто", color = Color.Gray, fontSize = 13.sp)
        } else {
            for ((id, count) in items) {
                Text(
                    text = "$id × $count",
                    color = Color(0xFFD6E4F0),
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier.padding(vertical = 2.dp),
                )
            }
        }
    }
}
