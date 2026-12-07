package org.oncraft.ui.desktop.activity

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.oncraft.activity.engine.FinaleResolver
import org.oncraft.activity.engine.QuestLogBuilder
import org.oncraft.activity.model.ChatMessage
import org.oncraft.activity.model.FinaleType
import org.oncraft.app.slices.root.RootSlices
import org.oncraft.i18n.Messages
import org.oncraft.player.model.PlayerState
import org.oncraft.session.api.quest.QuestCommand
import org.oncraft.ui.desktop.ActivityDetailScreen
import org.oncraft.ui.desktop.QuestActivityScreen
import org.oncraft.ui.desktop.quest.dispatchAtCurrentRevision
import org.oncraft.ui.desktop.world.AppShellState
import org.oncraft.ui.desktop.world.NavigationState

/**
 * Экран деталей активности, вынесенный из `Main.kt`.
 *
 * Здесь два режима одной ветки `when (screen)`:
 *  - **активный квест** — `QuestActivityScreen` с терминалом, финалом и социалкой;
 *  - **не принят** — `ActivityDetailScreen` с кнопкой «Принять».
 *
 * Логика финалов (TD-134/135/136) перенесена без изменений: экран финала
 * поднимается только для закрытого квеста, флаг `finale_*` снимается при
 * выходе и повторном приёме, выгорание форсирует финал.
 *
 * Всё состояние читается из `player` (mutableStateOf), поэтому после `restore`
 * экран обновляется через `PlayerStateChangedEvent`, а не локально.
 */
@Composable
internal fun ActivityDetailHost(
    root: RootSlices,
    appState: AppShellState,
    scope: CoroutineScope,
    navState: NavigationState,
    messages: Messages,
    player: PlayerState.Active?,
    activityId: String,
    facilityId: String?,
    navigateTo: (org.oncraft.ui.desktop.nav.Screen) -> Unit,
    returnTo: org.oncraft.ui.desktop.nav.Screen,
    /** ACTIVITY Фаза 4a: корень `content/images` для панели IMAGE. */
    imagesBaseDir: java.io.File = java.io.File(
        System.getProperty("oncraft.images.dir") ?: "content/images"
    ),
) {
    val activity = root.registry.activity.get(activityId)
    if (activity == null) {
        ActivityDetailScreen(
            activity = null,
            active = null,
            readOnly = true,
            onAccept = {},
            onAbandon = {},
            onToggleTracked = {},
            onCompleteTurnIn = {},
            onChooseStep = {},
            playerFlags = player?.flags ?: emptySet(),
            // ACTIVITY Фаза 6: значения для подстановки в текст.
            playerCredits = player?.credits ?: 0L,
            playerReputation = player?.reputation ?: emptyMap(),
            playerId = root.session.playerEngine.playerId,
            onBack = { navigateTo(returnTo) },
            messages = messages,
            debugMode = appState.appSettings.debugMode,
        )
        return
    }

    // Прямое чтение из player — mutableStateOf, обновляется через EventBus.
    val activeActivity = player?.activities?.active?.get(activityId)

    // TD-XXX: когда квест завершён, activeActivity == null, но финал сохраняется
    // в flags (finale_BURNED_OUT и т.д.) — без этого игрок видит пустой
    // ActivityDetailScreen вместо экрана финала.
    val flags = player?.flags ?: emptySet()
    val restoredFinaleType = flags
        .filter { it.startsWith("finale_") }
        .firstOrNull()
        ?.removePrefix("finale_")
        ?.let { FinaleType.valueOf(it) }

    if (activeActivity == null && restoredFinaleType == null) {
        // Квест не принят (или завершён без финала).
        ActivityDetailScreen(
            activity = activity,
            active = activeActivity,
            // TD-21.6-d: readOnly только для non-repeatable completed.
            readOnly = player?.activities?.isActive(activityId) != true &&
                player?.activities?.isCompleted(activityId) == true &&
                activity.repeatable != true,
            onAccept = {
                scope.launch {
                    root.session.quests.dispatchAtCurrentRevision(activityId) { id, activity, revision ->
                        QuestCommand.Accept(id, activity, revision)
                    }
                }
            },
            onAbandon = {
                scope.launch {
                    root.session.quests.dispatchAtCurrentRevision(activityId) { id, activity, revision ->
                        QuestCommand.Abandon(id, activity, revision)
                    }
                    navigateTo(returnTo)
                }
            },
            onToggleTracked = {
                scope.launch {
                    root.session.quests.dispatchAtCurrentRevision(activityId) { id, activity, revision ->
                        QuestCommand.ToggleTracked(id, activity, revision)
                    }
                }
            },
            onCompleteTurnIn = {
                scope.launch {
                    root.session.quests.dispatchAtCurrentRevision(activityId) { id, activity, revision ->
                        QuestCommand.CompleteTurnIn(id, activity, revision)
                    }
                    navigateTo(returnTo)
                }
            },
            onChooseStep = { choiceId ->
                scope.launch {
                    root.session.quests.dispatchAtCurrentRevision(activityId) { id, activity, revision ->
                        QuestCommand.Choose(id, activity, revision, choiceId)
                    }
                }
            },
            playerFlags = player?.flags ?: emptySet(),
            // ACTIVITY Фаза 6: значения для подстановки в текст.
            playerCredits = player?.credits ?: 0L,
            playerReputation = player?.reputation ?: emptyMap(),
            playerId = root.session.playerEngine.playerId,
            onBack = { navigateTo(returnTo) },
            messages = messages,
            debugMode = appState.appSettings.debugMode,
        )
        return
    }

    val statConfig = activity.statConfigId?.let { id -> root.registry.statConfigs[id] }
    val socialConfig = activity.socialConfigId?.let { id -> root.registry.socialConfigs[id] }
    val socialCandidates = root.session.socialOrchestrator.socialCandidates

    val currentStepDay = activity.steps
        .firstOrNull { it.id == activeActivity?.currentStepId }
        ?.day ?: 1

    val isSocialUsedToday =
        activeActivity?.questStats?.get("social_used_day_$currentStepDay") == 1

    // TD-163: передаём stepId — иначе реплики голосов дублируются во всех
    // окнах одного дня (резолв шёл по дню, не по шагу).
    val entries = remember(activeActivity?.currentStepId, player?.flags) {
        QuestLogBuilder.build(
            activity = activity,
            flags = player?.flags ?: emptySet(),
            questMode = activeActivity?.questMode,
            playerId = root.session.playerEngine.playerId,
            startedAtTick = activeActivity?.startedAtTick ?: 0L,
            currentDay = currentStepDay,
            stepId = activeActivity?.currentStepId,
        )
    }

    // TD-197/200: реакции ботов пишет SocialSessionOrchestrator через pendingChat,
    // отдельный EventBus-обработчик больше не нужен. Здесь — только очистка
    // при смене активности.
    val botReplies = remember { mutableStateListOf<ChatMessage>() }
    LaunchedEffect(activityId) {
        botReplies.clear()
    }

    // TD-135: restoredFinaleType НЕ в ключах remember — иначе флаг, прилетающий
    // асинхронно, пересоздаёт state и экран мигает.
    var finaleResult by remember(activityId) {
        val activeAct = activeActivity
        val curStep = activeAct?.let { act ->
            activity.steps.firstOrNull { step -> step.id == act.currentStepId }
        }
        // TD-134: phase == FINALE у d5_trigger — это шаг с кнопками, а не завершение.
        val isSavedTerminal = curStep?.id?.startsWith("finale_") == true
        val savedType = if (activeAct == null || isSavedTerminal) restoredFinaleType else null
        mutableStateOf(savedType?.let { FinaleResolver.createResultByType(it) })
    }

    // TD-136: поднимаем финал ТОЛЬКО для закрытого квеста (activeActivity == null).
    // Иначе игрок, вышедший в HUD посреди квеста, вернётся к чужому экрану финала.
    LaunchedEffect(restoredFinaleType, activeActivity == null) {
        if (finaleResult == null && restoredFinaleType != null && activeActivity == null) {
            finaleResult = FinaleResolver.createResultByType(restoredFinaleType)
        }
    }

    val currentStep = activeActivity?.let { a ->
        activity.steps.firstOrNull { it.id == a.currentStepId }
    }

    /**
     * ACTIVITY Фаза 3: единая точка разрешения финала.
     *
     * Если у активности есть `finaleRules` — работает data-driven
     * резолвер; иначе — старый захардкоженный путь (обратная совместимость).
     * Логика выбора живёт в [org.oncraft.activity.engine.DataDrivenFinaleResolver].
     */
    fun resolveFinale(
        active: org.oncraft.activity.model.ActiveActivity,
        config: org.oncraft.stat.model.StatConfig,
        flags: Set<String>,
    ): org.oncraft.activity.model.FinaleResult =
        org.oncraft.activity.engine.DataDrivenFinaleResolver.resolve(
            rules = activity?.finaleRules ?: emptyList(),
            active = active,
            statConfig = config,
            playerFlags = flags,
            seed = root.config.gameSeed,
            // ACTIVITY Фаза 5: настоящий счётчик посещений.
            // Без этой строки `FinaleCondition.StepVisited` всегда даёт false
            // (провайдер по умолчанию null) — финал на посещении не сработал бы
            // никогда, причём молча.
            visitedStepsProvider = { stepId -> active.visitCount(stepId) > 0 },
        )

    // TD-134: финал НЕ считается автоматически по фазе FINALE — только
    // восстановление потерянного шага на терминальном finale_*.
    LaunchedEffect(activeActivity?.currentStepId, currentStep?.id) {
        try {
            if (finaleResult == null) {
                val currentActive = activeActivity ?: return@LaunchedEffect
                val isTerminalStep = currentActive.currentStepId.startsWith("finale_")
                if (isTerminalStep && currentStep == null) {
                    val config = statConfig
                    if (config != null) {
                        val threshold = config.schema.teamThreshold(4) ?: 400
                        val currentFlags = player?.flags ?: emptySet()
                        val result = resolveFinale(currentActive, config, currentFlags)
                        finaleResult = result

                        if (currentFlags.none { it.startsWith("finale_") }) {
                            scope.launch {
                                root.session.playerEngine.updateActive(root.session.currentTick()) { state ->
                                    state.copy(flags = state.flags + "finale_${result.type.name}")
                                }
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            println("!!! ОШИБКА В LAUNCHEDEFFECT: ${e.stackTraceToString()}")
            finaleResult = FinaleResolver.createResultByType(FinaleType.DEAD_ENGINE)
        }
    }

    val isTerminalStep = currentStep?.id?.startsWith("finale_") == true

    // TD-125: принудительный финал при выгорании > 100.
    val isBurnedOut = (activeActivity?.questStats?.get("burnout") ?: 0) > 100
    val forcedFinale = if (isBurnedOut) {
        val result = FinaleResolver.createResultByType(FinaleType.BURNED_OUT)
        if ((player?.flags ?: emptySet()).none { it.startsWith("finale_") }) {
            scope.launch {
                root.session.playerEngine.updateActive(root.session.currentTick()) { state ->
                    state.copy(flags = state.flags + "finale_${result.type.name}")
                }
            }
        }
        result
    } else if (currentStep == null && isTerminalStep) {
        // Шаг потерялся на терминальном шаге — баг JSON.
        val threshold = statConfig?.schema?.teamThreshold(4) ?: 400
        val currentFlags = player?.flags ?: emptySet()
        statConfig?.let { resolveFinale(activeActivity!!, it, currentFlags) }
    } else {
        null
    }

    val finalToDisplay = forcedFinale ?: finaleResult

    // TD-169: фраза от движка, ожидающая анимации набора.
    val pendingChatNow = root.session.socialOrchestrator.pendingChat
    val pendingPhrase = pendingChatNow?.phrase?.text

    // TD-203/214: страховка — если поле ввода не отрисовано, фраза не попадёт
    // в лог никогда. flushPendingChat сам проверит, что это ТОТ ЖЕ pendingChat.
    // TD-214: расчёт = печать фразы + задержка каждой реплики бота + запас.
    // botReactions.size × botMessageDelayMs — иначе при 3000 мс и 5 ботах
    // фолбэк сработает раньше очереди → сломает порядок.
    val botMessageDelayMs = appState.appSettings.botMessageDelayMs
    LaunchedEffect(pendingChatNow, botMessageDelayMs) {
        val pc = pendingChatNow ?: return@LaunchedEffect
        val printMs = (pc.phrase.text.length * 20L).coerceAtLeast(500L)
        val botDelayMs = pc.botReactions.size * botMessageDelayMs
        val estimatedMs = printMs + botDelayMs + 500L
        kotlinx.coroutines.delay(estimatedMs)
        root.session.socialOrchestrator.flushPendingChat(pc, root.session.currentTick())
    }

    QuestActivityScreen(
        activity = activity,
        active = activeActivity,
        entries = entries,
        statConfig = statConfig,
        socialConfig = socialConfig,
        socialCandidates = socialCandidates,
        isSocialUsedToday = isSocialUsedToday,
        playerId = root.session.playerEngine.playerId,
        playerFlags = player?.flags ?: emptySet(),
        // ACTIVITY Фаза 4b: группа для вкладки «ОБЩЕЕ».
        playerGroup = player?.group,
        playerCredits = player?.credits ?: 0L,
        playerReputation = player?.reputation ?: emptyMap(),
        finaleResult = finalToDisplay,
        extraLogEntries = emptyList(),
        imageManifest = root.registry.imageManifest,
        imagesBaseDir = imagesBaseDir,
        pendingPhrase = pendingPhrase,
        onPendingPhraseTyped = {
            val pc = root.session.socialOrchestrator.pendingChat
            if (pc != null) {
                scope.launch { root.session.socialOrchestrator.flushPendingChat(pc, root.session.currentTick()) }
            }
        },
        botMessageDelayMs = botMessageDelayMs,
        onSendChatMessage = { text ->
            scope.launch {
                root.session.playerEngine.updateActive(root.session.currentTick()) { state ->
                    val act = state.activities.active[activityId] ?: return@updateActive state
                    val msg = org.oncraft.activity.model.Chat.player(
                        day = currentStepDay,
                        text = text,
                        stepId = act.currentStepId,
                    )
                    val newLog = (act.chatLog + msg).takeLast(60)
                    state.copy(
                        activities = state.activities.copy(
                            active = state.activities.active +
                                (activityId to act.copy(chatLog = newLog)),
                        ),
                    )
                }
            }
        },
        onAccept = {
            scope.launch {
                // TD-136: снимаем старый финальный флаг при повторном приёме.
                root.session.playerEngine.updateActive(root.session.currentTick()) { state ->
                    state.copy(flags = state.flags.filterNot { it.startsWith("finale_") }.toSet())
                }
                root.session.quests.dispatchAtCurrentRevision(activityId) { id, activity, revision ->
                    QuestCommand.Accept(id, activity, revision)
                }
            }
        },
        onChooseChoice = { choiceId ->
            // Финал считаем ТОЛЬКО если нажата финальная кнопка.
            val isFinalChoice = choiceId.contains("submit") ||
                choiceId.contains("refuse") ||
                choiceId.contains("desert") ||
                choiceId.contains("d5_final")

            if (isFinalChoice && statConfig != null) {
                activeActivity?.let { currentActive ->
                    val threshold = statConfig.schema.teamThreshold(4) ?: 400
                    val currentFlags = player?.flags ?: emptySet()
                    val result = FinaleResolver.resolve(currentActive, statConfig, threshold, currentFlags)
                    finaleResult = result

                    if (currentFlags.none { it.startsWith("finale_") }) {
                        scope.launch {
                            root.session.playerEngine.updateActive(root.session.currentTick()) { state ->
                                state.copy(flags = state.flags + "finale_${result.type.name}")
                            }
                        }
                    }
                }
            }

            scope.launch {
                root.session.quests.dispatchAtCurrentRevision(activityId) { id, activity, revision ->
                    QuestCommand.Choose(id, activity, revision, choiceId)
                }
            }
        },
        onBack = {
            finaleResult = null
            botReplies.clear()
            // TD-135: без очистки флага finale_* он остаётся в PlayerState.flags.
            scope.launch {
                root.session.playerEngine.updateActive(root.session.currentTick()) { state ->
                    state.copy(flags = state.flags.filterNot { it.startsWith("finale_") }.toSet())
                }
            }
            navigateTo(returnTo)
        },
        onAbandon = {
            scope.launch {
                root.session.quests.dispatchAtCurrentRevision(activityId) { id, activity, revision ->
                    QuestCommand.Abandon(id, activity, revision)
                }
                root.session.playerEngine.updateActive(root.session.currentTick()) { state ->
                    state.copy(flags = state.flags.filterNot { it.startsWith("finale_") }.toSet())
                }
                navigateTo(returnTo)
            }
        },
        onToggleTracked = {
            scope.launch {
                root.session.quests.dispatchAtCurrentRevision(activityId) { id, activity, revision ->
                    QuestCommand.ToggleTracked(id, activity, revision)
                }
            }
        },
        onConfirmSocial = { targetId, action ->
            scope.launch {
                if (socialConfig != null && statConfig != null) {
                    // Детерминированный rng: тик и id уже есть рядом.
                    //
                    // Раньше здесь стоял `Random.Default` — социальное действие
                    // давало разные последствия (и разные реплики в `chatLog`)
                    // при воспроизведении одного и того же сейва.
                    val tick = root.session.currentTick()
                    val seed = ("${activity.id}|${action.id}|$tick").hashCode()
                    root.session.socialOrchestrator.applySocialAction(
                        actionId = action.id,
                        socialConfig = socialConfig,
                        statConfig = statConfig,
                        actorId = root.session.playerEngine.playerId,
                        activityId = activity.id,
                        targetId = targetId,
                        currentDay = currentStepDay,
                        systemId = null,
                        tick = tick,
                        rng = kotlin.random.Random(seed),
                    )
                }
            }
        },
        // ACTIVITY Фаза 5: исход мини-игры → движок квестов.
        // Строка ('win'/'lose'/'abort') — экран не знает, какой исход
        // правильный: это решает сама игра через `outcome()`.
        onCompleteMinigame = { outcome ->
            scope.launch {
                root.session.quests.dispatchAtCurrentRevision(activityId) { id, activity, revision ->
                    QuestCommand.CompleteMinigame(id, activity, revision, outcome)
                }
            }
        },
        onSubmitInput = { value ->
            scope.launch {
                root.session.quests.dispatchAtCurrentRevision(activityId) { id, activity, revision ->
                    QuestCommand.SubmitInput(id, activity, revision, value)
                }
            }
        },
    )
}
