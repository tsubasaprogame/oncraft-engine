package org.oncraft.app.slices.session.activity

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.oncraft.activity.engine.ActivityEngine
import org.oncraft.activity.engine.ActivityEventFactory
import org.oncraft.activity.engine.ItemChecker
import org.oncraft.activity.model.Action
import org.oncraft.activity.model.ActionType
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.activity.model.ActivityState
import org.oncraft.activity.model.ActiveActivity
import org.oncraft.activity.model.Reward
import org.oncraft.core.errors.Result
import org.oncraft.event.model.EventBus
import org.oncraft.event.model.GameEvent
import org.oncraft.player.engine.PlayerEngine
import org.oncraft.player.model.PlayerState

/**
 * TD-21: ActivitySlices — актор обработки Activity-событий.
 *
 * Зачем актор:
 *  - EventBus sync, но PlayerEngine suspend.
 *  - runBlocking в listener блокирует publisher.
 *  - Нужна последовательная обработка в одном месте.
 *
 * Архитектура:
 *  - Channel<QueueMessage>(UNLIMITED) — FIFO очередь событий и barrier.
 *  - enqueue(event) — non-blocking trySend из EventBus listener.
 *  - Одна корутина в scope — consume, processEvent(), awaitIdle barrier.
 *  - Mutex — сериализация (защита от гонок с другими операциями).
 *
 * Lifecycle:
 *  - Создаётся в SessionSlices.load().
 *  - Запускает корутину в init.
 *  - close() — graceful shutdown.
 */
class ActivitySlices(
    private val engine: ActivityEngine,
    private val registry: ActivityRegistry,
    private val playerEngine: PlayerEngine,
    private val eventBus: EventBus,
    private val playerId: String,
    private val itemChecker: ItemChecker,
    private val statConfigs: Map<String, org.oncraft.stat.model.StatConfig>,
    /**
     * ACTIVITY Фаза 5: журнал команд для реплея.
     *
     * Раньше лог вёл только `SystemSession` (полёт/бой), и ни одно
     * квестовое действие в реплей не попадало — расхождение было
     * невидимым до несовпадения финала. Теперь тот же экземпляр
     * получает и сессия, и этот слайс.
     *
     * `null` — тесты и сценарии без реплея.
     */
    private val commandLog: org.oncraft.replay.log.CommandLog? = null,
) {

    private sealed interface QueueMessage {
        data class Event(val event: GameEvent) : QueueMessage
        data class Barrier(val completion: CompletableDeferred<Unit>) : QueueMessage
    }

    private val channel = Channel<QueueMessage>(Channel.UNLIMITED)
    private val mutex = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val pendingBarriers = java.util.concurrent.ConcurrentHashMap.newKeySet<CompletableDeferred<Unit>>()

    companion object {
        /**
         * TD-133: burnout живёт до 200 (docs/QUESTS.md), остальные ресурсы — до 100.
         *
         * Берётся из `ActivityEngine`: единственный источник правды.
         * Раньше здесь было своё `200` — и правка одного числа
         * в одном модуле оставляла другое врать.
         */
        private val BURNOUT_CAP = ActivityEngine.BURNOUT_CAP

        private fun resourceMax(resourceId: String): Int =
            if (resourceId == "burnout") BURNOUT_CAP else 100

        /**
         * TD-140: инициализация questStats из statConfig.
         *
         * Заполняет карту начальными значениями всех параметров и ресурсов.
         * Без этого questStats = emptyMap(), и каждое чтение вынуждено писать
         * fallback: `?: statConfig.schema.findParameter(id)?.start ?: resources.findResource(id)?.start ?: 0`.
         *
         * @param statConfig конфигурация статов квеста (берётся из Activity.statConfigId)
         * @param existingStats существующие значения (для миграции старых сейвов —
         *   ключи, которых нет в statConfig, сохраняются)
         */
        fun initialQuestStats(
            statConfig: org.oncraft.stat.model.StatConfig,
            existingStats: Map<String, Int> = emptyMap(),
        ): Map<String, Int> {
            val stats = mutableMapOf<String, Int>()
            // Сначала — существующие (для миграции старых сейвов).
            stats.putAll(existingStats)
            // Затем — начальные из конфига (перезаписывают только ключи из конфига).
            statConfig.schema.parameters.forEach { stats[it.id.raw] = it.start }
            statConfig.resources.resources.forEach { stats[it.id.raw] = it.start }
            return stats.toMap()
        }
    }

    /**
     * TD-140: подменить questStats в ActiveActivity на инициализированные.
     *
     * Находит ActiveActivity по activityId в activitiesState,
     * заменяет questStats на initialQuestStats(statConfig, existingQuestStats).
     * Если statConfigId null или statConfig не найден — возвращает state без изменений.
     */
    private fun initializeQuestStats(
        activity: Activity,
        activitiesState: ActivityState,
    ): ActivityState {
        val statConfigId = activity.statConfigId ?: return activitiesState
        val statConfig = statConfigs[statConfigId] ?: return activitiesState

        val active = activitiesState.active[activity.id] ?: return activitiesState
        val existingQuestStats = active.questStats
        // Если questStats уже не пустой — возможно, это миграция (старый сейв).
        // Всё равно пересчитываем, но сохраняем ключи, которых нет в конфиге.
        val initialized = initialQuestStats(statConfig, existingQuestStats)
        if (initialized == existingQuestStats) return activitiesState

        val updatedActive = active.copy(questStats = initialized)
        return activitiesState.copy(
            active = activitiesState.active + (activity.id to updatedActive)
        )
    }

    @Volatile
    var currentTick: Long = 0L

    init {
        scope.launch {
            for (message in channel) {
                mutex.withLock {
                    when (message) {
                        is QueueMessage.Event -> try {
                            processEvent(message.event)
                        } catch (e: Exception) {
                            System.err.println(
                                "[Activity] process failed for ${message.event::class.simpleName}: ${e.message}"
                            )
                        }
                        is QueueMessage.Barrier -> {
                            pendingBarriers.remove(message.completion)
                            message.completion.complete(Unit)
                        }
                    }
                }
            }
        }
    }

    /**
     * TD-140: миграция старых сейвов.
     *
     * Проверяет все активные Activity: если questStats пустой и у Activity
     * есть statConfigId — инициализирует questStats из конфига.
     *
     * Вызывается ОДИН РАЗ при загрузке сессии из SessionSlices.
     */
    suspend fun migrateQuestStats() {
        mutex.withLock {
            val currentState = readPlayerState() ?: return@withLock
            var changed = false
            val updatedActive = stateOfGroup(currentState).active.mapValues { (activityId, active) ->
                if (active.questStats.isEmpty()) {
                    val activity = registry.get(activityId)
                    if (activity != null && activity.statConfigId != null) {
                        val statConfig = statConfigs[activity.statConfigId]
                        if (statConfig != null) {
                            changed = true
                            System.err.println("[Activity] Migrated questStats for $activityId")
                            active.copy(questStats = initialQuestStats(statConfig))
                        } else {
                            active
                        }
                    } else {
                        active
                    }
                } else {
                    active
                }
            }
            if (changed) {
                playerEngine.updateActive {
                    currentState.copy(activities = stateOfGroup(currentState).copy(active = updatedActive))
                }
            }
        }
    }

    /**
     * Enqueue event для обработки. Non-blocking.
     * Вызывается из EventBus listener.
     */
    fun enqueue(event: GameEvent) {
        channel.trySend(QueueMessage.Event(event))
    }

    suspend fun awaitIdle() {
        val completion = CompletableDeferred<Unit>()
        pendingBarriers.add(completion)
        val sent = channel.trySend(QueueMessage.Barrier(completion))
        if (sent.isFailure) {
            pendingBarriers.remove(completion)
            completion.complete(Unit)
        }
        completion.await()
    }

    /**
     * Graceful shutdown.
     */
    fun close() {
        channel.close()
        scope.cancel()
        pendingBarriers.forEach { it.complete(Unit) }
        pendingBarriers.clear()
    }

    /**
     * Принять Activity. Идемпотентно: повторный accept — noop.
     * Возвращает true если Activity была добавлена.
     */
    suspend fun accept(activityId: String): Boolean {
        System.err.println("[Activity] accept called: $activityId")
        return mutex.withLock { acceptLocked(activityId) }
    }

    /**
     * TD-21.2: тело accept без mutex.withLock — для вызова из
     * offerFromEvent (уже держит mutex). Публичный accept — обёртка.
     */
    private suspend fun acceptLocked(activityId: String): Boolean {
        val currentState = readPlayerState() ?: return false
        if (stateOfGroup(currentState).isActive(activityId)) {
            System.err.println("[Activity] $activityId already active — skip")
            return false
        }
        val activity = registry.get(activityId)
        if (activity == null) {
            System.err.println("[Activity] $activityId not found in registry")
            return false
        }
        if (!activity.repeatable && stateOfGroup(currentState).isCompleted(activityId)) {
            System.err.println("[Activity] $activityId completed (non-repeatable) — skip")
            return false
        }
        val newActivitiesState = engine.start(
            activityId = activityId,
            currentState = stateOfGroup(currentState),
            currentTick = currentTick,
            playerFlags = currentState.flags,
        )
        if (newActivitiesState == stateOfGroup(currentState)) {
            System.err.println("[Activity] $activityId no state change — skip")
            return false
        }
        // TD-140: инициализировать questStats из statConfig.
        //
        // С 2026-10-23 движок сам заполняет questStats (ему передаётся
        // statConfigs), поэтому здесь обычно ничего не меняется — функция
        // идемпотентна. Оставлено как страховка: если ActivityEngine создан
        // без конфигов (тесты, будущие вызовы), квест всё равно получит статы.
        val initializedState = initializeQuestStats(
            activity = activity,
            activitiesState = newActivitiesState,
        )
        // TD-21.6-d: auto-track новая Activity, чтобы игрок видел её в HUD.
        val trackedState = if (initializedState.trackedIds.contains(activityId)) {
            initializedState
        } else {
            initializedState.toggleTracked(activityId)
        }
        val updated = currentState.copy(
            activities = trackedState,
            version = currentState.version + 1,
        )
        playerEngine.restore(updated)
        eventBus.publish(
            ActivityEventFactory.started(
                playerId = playerId,
                activity = activity,
            )
        )
        System.err.println("[Activity] $activityId accepted (state saved)")
        return true
    }

    /**
     * TD-21.2: auto-accept activity по событию (source PLANET / EVENT).
     * Skyrim-style: триггер активирует activity мгновенно.
     * ВНИМАНИЕ: вызывается из processEvent (уже держит mutex).
     */
    private suspend fun offerFromEvent(event: GameEvent) {
        val all = registry.all()
        for (activity in all) {
            if (activity.source == org.oncraft.activity.model.ActivitySource.PLANET ||
                activity.source == org.oncraft.activity.model.ActivitySource.EVENT
            ) {
                if (engine.matchesTrigger(activity, event, playerId)) {
                    val sourceId = when (activity.source) {
                        org.oncraft.activity.model.ActivitySource.PLANET -> activity.planetId
                        org.oncraft.activity.model.ActivitySource.EVENT -> activity.eventKind
                        else -> null
                    }
                    val accepted = acceptLocked(activity.id)
                    if (accepted) {
                        System.err.println("[Activity] auto-offered from ${activity.source}: ${activity.id}")
                        eventBus.publish(
                            ActivityEventFactory.offered(
                                playerId = playerId,
                                activity = activity,
                                sourceId = sourceId,
                            )
                        )
                    }
                }
            }
        }
    }

    /**
     * Отменить Activity.
     */
    suspend fun abandon(activityId: String): Boolean {
        return mutex.withLock {
            val currentState = readPlayerState() ?: return@withLock false
            if (!stateOfGroup(currentState).isActive(activityId)) return@withLock false
            val newActivitiesState = engine.abandon(activityId, stateOfGroup(currentState))
            playerEngine.updateActive {
                currentState.copy(
                    activities = newActivitiesState,
                    version = currentState.version + 1,
                )
            }
            eventBus.publish(
                ActivityEventFactory.abandoned(
                    playerId = playerId,
                    activityId = activityId,
                )
            )
            true
        }
    }

    /**
     * TD-136: принудительный рестарт Activity.
     *
     * Отличие от accept(): не отбивается проверкой isCompleted — completed
     * снимается явно, а активная запись пересоздаётся с полным сбросом полей.
     * Нужен для кнопки «Переиграть»: corelib имеет repeatable = false, и
     * accept после прохождения молча ничего не делает.
     *
     * Мутации идут одним updateActive (внутри PlayerEngine под restoreMutex),
     * событие публикуется СНАРУЖИ — иначе подписчик на started(), зашедший в
     * ActivitySlices, упрётся в тот же mutex.
     */
    suspend fun restart(activityId: String, activity: Activity): Boolean {
        // TD-140: инициализировать questStats из statConfig.
        val statConfigId = activity.statConfigId
        val statConfig = statConfigId?.let { statConfigs[it] }
        val initialStats = statConfig?.let { initialQuestStats(it) } ?: emptyMap()

        val fresh = ActiveActivity(
            activityId = activityId,
            currentStepId = activity.firstStep.id,
            progress = 0,
            startedAtTick = currentTick,
            registryVersion = activity.version,
            tracked = false,
            readyToTurnIn = false,
            questStats = initialStats,
            questMode = null,
            botStats = emptyMap(),
            noSleepNights = 0,
            canDoEvening = true,
            lastMessage = null,
            chatLog = emptyList(),
        )

        var changed = false
        playerEngine.updateActive { state ->
            changed = true
            state.copy(
                // TD-136: снимаем финальный флаг, иначе при следующем входе
                // LaunchedEffect(restoredFinaleType) поднимет старый финал.
                flags = state.flags.filterNot { it.startsWith("finale_") }.toSet(),
                activities = state.activities.copy(
                    active = state.activities.active + (activityId to fresh),
                    completed = state.activities.completed - activityId,
                ),
                version = state.version + 1,
            )
        }

        // Событие — только если updateActive реально применился (в трансформе стоял changed).
        // Ошибка "player is not active" даёт Result.Failure и changed = false.
        if (changed) {
            eventBus.publish(ActivityEventFactory.started(playerId = playerId, activity = activity))
        }
        return changed
    }

    /**
     * TD-21.1: переключить track у активной Activity.
     * true если activity была active и track изменился.
     */
    suspend fun toggleTracked(activityId: String): Boolean {
        return mutex.withLock {
            val currentState = readPlayerState() ?: return@withLock false
            if (!stateOfGroup(currentState).isActive(activityId)) return@withLock false
            val newActivitiesState = stateOfGroup(currentState).toggleTracked(activityId)
            if (newActivitiesState == stateOfGroup(currentState)) return@withLock false
            playerEngine.updateActive {
                currentState.copy(
                    activities = newActivitiesState,
                    version = currentState.version + 1,
                )
            }
            true
        }
    }

    /**
     * TD-21.6: сдать Activity выдающему.
     *
     * Вызывается из UI (кнопка "Сдать" в ActivityDetail) или из
     * диалога (DialogueAction.completeActivity).
     *
     * Проверяет readyToTurnIn, применяет reward, публикует completed.
     */
    suspend fun completeTurnIn(activityId: String): Boolean {
        return mutex.withLock {
            val currentState = readPlayerState() ?: return@withLock false
            val active = stateOfGroup(currentState).findActive(activityId)
                ?: return@withLock false
            if (!active.readyToTurnIn) return@withLock false

            val result = engine.turnIn(
                activityId = activityId,
                currentState = stateOfGroup(currentState),
                playerId = playerId,
            )
            if (!result.advanced) return@withLock false

            applyRewards(result.pendingRewards)
            applyActions(result.pendingActions)

            // TD-21.6-f-reward-fix: applyRewards мутирует PlayerState через
            // playerEngine.addCredits/addReputation. Читаем state ЗАНОВО,
            // чтобы credits/reputation не были затёрты старым снимком.
            // Используем updateActive вместо restore — не теряем concurrent flags от SocialOrchestrator.
            val freshState = readPlayerState() ?: return@withLock false
            playerEngine.updateActive {
                freshState.copy(
                    activities = result.newState,
                    version = freshState.version + 1,
                )
            }

            result.publishedEvents.forEach { eventBus.publish(it) }

            true
        }
    }

    // === Приватная логика ===

    /**
     * TD-22-quest-corelib: выбор игрока на CHOICE-шаге.
     * Аналог processEvent, но триггерится не событием, а UI.
     */
    suspend fun chooseStep(activityId: String, choiceId: String): Boolean {
        return mutex.withLock {
            val currentState = readPlayerState() ?: return@withLock false
            val result = engine.chooseStep(
                activityId = activityId,
                choiceId = choiceId,
                currentState = stateOfGroup(currentState),
                currentTick = currentTick,
                playerId = playerId,
                // ACTIVITY Фаза 5: гейтинг опций требует флаги игрока;
                // без них любой Choice.condition с FlagSet/FlagNotSet
                // всегда давал бы false и блокировал все условные выборы.
                playerFlags = currentState.flags,
                // ACTIVITY Фаза 5: гейтинг по посещениям тоже должен
                // работать при прямом вызове, не только в UI.
                visitedStepsProvider = { stepId ->
                    stateOfGroup(currentState).findActive(activityId)?.visitCount(stepId)?.let { it > 0 } ?: false
                },
            )
            if (!result.advanced) return@withLock false

            // ACTIVITY Фаза 5: пишем ПОСЛЕ проверки advanced — иначе
            // заблокированный выбор оставлял бы в логе запись о действии,
            // которого не было, и реплей разошёлся бы с реальностью.
            logQuestCommand(
                kind = org.oncraft.replay.model.CommandKind.QUEST_CHOICE,
                payload = mapOf("activityId" to activityId, "choiceId" to choiceId),
            )

            applyRewards(result.pendingRewards)
            applyActions(result.pendingActions)
            writeActivities(result.newState)
            result.publishedEvents.forEach { eventBus.publish(it) }
            true
        }
    }

    /**
     * ACTIVITY Фаза 5: ввод игрока на шаге с `Step.input`.
     *
     * Аналог [chooseStep], но источник — поле ввода, а не кнопка.
     * Возвращает `true`, если значение принято и состояние изменилось:
     * неверный символ в числовом поле — это не ошибка квеста, а обычный
     * UX-фидбек, поэтому `false` без исключения.
     */
    suspend fun submitInput(activityId: String, value: String): Boolean {
        return mutex.withLock {
            val currentState = readPlayerState() ?: return@withLock false
            val updated = engine.submitInput(
                activityId = activityId,
                rawValue = value,
                currentState = stateOfGroup(currentState),
            )
            if (updated == stateOfGroup(currentState)) return@withLock false
            // Пишем только принятый ввод: мусор в числовом поле
            // не должен попадать в реплей как действие.
            logQuestCommand(
                kind = org.oncraft.replay.model.CommandKind.QUEST_INPUT,
                payload = mapOf("activityId" to activityId, "value" to value),
            )
            writeActivities(updated)
            true
        }
    }

    /**
     * ACTIVITY Фаза 5: завершить мини-игру на текущем шаге.
     *
     * Вызывается слоем UI, когда игра дошла до исхода. Исход передаётся
     * строкой (`"win"`/`"lose"`/`"abort"`): `ActivitySlices` не зависит
     * от `:minigame-model` так же, как и движок.
     *
     * Неизвестный исход или шаг без игры возвращают `false` без исключения:
     * это может быть устаревший клиент или повторная доставка события.
     */
    suspend fun completeMinigame(activityId: String, outcome: String): Boolean {
        return mutex.withLock {
            val currentState = readPlayerState() ?: return@withLock false
            val result = engine.completeMinigame(
                activityId = activityId,
                outcome = outcome,
                currentState = stateOfGroup(currentState),
                currentTick = currentTick,
                playerId = playerId,
                playerFlags = currentState.flags,
            )
            if (!result.advanced) return@withLock false

            // Пишем только состоявшийся исход: попытка завершить игру,
            // которой нет, не должна попадать в реплей.
            logQuestCommand(
                kind = org.oncraft.replay.model.CommandKind.QUEST_STEP,
                payload = mapOf("activityId" to activityId, "minigame" to outcome),
            )

            applyRewards(result.pendingRewards)
            applyActions(result.pendingActions)
            writeActivities(result.newState)
            result.publishedEvents.forEach { eventBus.publish(it) }
            true
        }
    }

    /**
     * ACTIVITY Фаза 5: записать квестовую команду в журнал реплея.
     *
     * Не бросает: сбой записи — это потеря реплея, а не потеря сессии.
     * Ровно та же политика, что у `SystemSession.logCommand`.
     */
    private fun logQuestCommand(
        kind: org.oncraft.replay.model.CommandKind,
        payload: Any,
    ) {
        val log = commandLog ?: return
        try {
            log.append(
                tick = currentTick,
                playerId = playerId,
                kind = kind,
                payload = org.oncraft.replay.log.CommandPayload.encode(payload),
            )
        } catch (e: Exception) {
            System.err.println("[Activity] quest command log failed: ${e.message}")
        }
    }

    private suspend fun processEvent(event: GameEvent) {
        // TD-AUDIT: отладочный println убран — он писал на КАЖДОЕ событие,
        // а события идут на каждом тике (движение, бой). Лог был мусором.

        // TD-21.2: сначала — auto-accept новых activity по триггеру.
        try {
            offerFromEvent(event)
        } catch (e: Exception) {
            System.err.println("[Activity] offerFromEvent failed: ${e.message}")
        }

        // Затем — прогресс уже активных.
        val currentState = readPlayerState() ?: return
        val result = engine.progress(
            event = event,
            currentState = stateOfGroup(currentState),
            currentTick = currentTick,
            playerId = playerId,
            itemChecker = itemChecker,
        )
        if (!result.advanced) return

        applyRewards(result.pendingRewards)
        applyActions(result.pendingActions)
        writeActivities(result.newState)
        result.publishedEvents.forEach { eventBus.publish(it) }
    }

    private suspend fun readPlayerState(): PlayerState.Active? {
        val current = playerEngine.current()
        return (current as? org.oncraft.core.errors.Result.Success)?.value as? PlayerState.Active
    }

    /**
     * ACTIVITY Фаза 4b: квестовое состояние *моего* игрока.
     *
     * В соло ([GroupActivity.isSolo] или отсутствие группы) — это
     * `activities` игрока. В коопе — его личная доска внутри группы.
     *
     * Отдельной ветки «соло» нет намеренно: `GroupActivity.stateOf`
     * уже возвращает `shared`, когда личных досок нет.
     */
    private fun stateOfGroup(player: PlayerState.Active): org.oncraft.activity.model.ActivityState =
        player.group?.stateOf(playerId) ?: player.activities

    private suspend fun writeActivities(newState: ActivityState) {
        playerEngine.updateActive { current ->
            val attempts = recordNewlyCompleted(current.attempts, current.activities, newState)
            val group = current.group
            if (group == null) {
                current.copy(
                    activities = newState,
                    attempts = attempts,
                    version = current.version + 1,
                )
            } else {
                current.copy(
                    activities = newState,
                    group = group.withStateOf(playerId, newState),
                    attempts = attempts,
                    version = current.version + 1,
                )
            }
        }
    }

    /**
     * ACTIVITY Фаза 5: записать попытку для каждой активности, закрытой
     * в этом обновлении.
     *
     * Пишем именно здесь, в единственной точке записи состояния: иначе
     * пришлось бы дублировать вызов в chooseStep, submitInput и
     * processEvent, и один из них обязательно забыли бы — тогда
     * `attemptNumber` для части квестов оставался бы 1 навсегда.
     *
     * Запись append-only и только для **новых** завершений (разница
     * `completed` до и после), поэтому повторный вызов на том же состоянии
     * дубля не даст.
     */
    private fun recordNewlyCompleted(
        attempts: org.oncraft.activity.model.AttemptLog,
        before: ActivityState,
        after: ActivityState,
    ): org.oncraft.activity.model.AttemptLog {
        val newly = after.completed - before.completed
        if (newly.isEmpty()) return attempts

        var result = attempts
        for (activityId in newly) {
            val number = result.nextAttemptNumber(activityId)
            result = result.withAttempt(
                org.oncraft.activity.model.ActivityAttempt(
                    activityId = activityId,
                    attemptNumber = number,
                    closedAtTick = currentTick,
                    finaleId = after.active[activityId]?.currentStepId,
                ),
            )
            System.err.println("[Activity] attempt #$number recorded for $activityId")
        }
        return result
    }

    private suspend fun applyRewards(rewards: List<Reward>) {
        for (reward in rewards) {
            if (reward.credits > 0) {
                playerEngine.addCredits(reward.credits)
            }
            for (item in reward.items) {
                playerEngine.addItem(item.itemId, item.count)
            }
            for ((factionId, delta) in reward.reputation) {
                if (delta != 0) {
                    playerEngine.addReputation(factionId, delta)
                }
            }
            // unlocks и nextActivities — TODO шаг 4c.
        }
    }

    private suspend fun applyActions(actions: List<Action>) {
        // TD-121: собираем ресурсные действия для накопления
        val resourceActions = actions.filter {
            it.type == ActionType.SET_RESOURCE || it.type == ActionType.ADD_RESOURCE
        }
        // Берём activeActivity один раз — нужен и для STAT_ACTION, и для ресурсов
        val currentState = readPlayerState() ?: return
        val activeActivity = stateOfGroup(currentState).active.values.firstOrNull() ?: return

        for (action in actions) {
            when (action.type) {
                ActionType.GIVE_CREDITS -> {
                    if (action.amount > 0) playerEngine.addCredits(action.amount)
                }
                ActionType.GIVE_ITEM -> {
                    val itemId = action.itemId ?: continue
                    playerEngine.addItem(itemId, action.count)
                }
                ActionType.ADD_REPUTATION -> {
                    val fid = action.factionId ?: continue
                    if (action.delta != 0) playerEngine.addReputation(fid, action.delta)
                }
                ActionType.UNLOCK_ACTIVITY -> {
                    // TODO шаг 4c: авто-старт следующей Activity.
                }
                ActionType.UNLOCK_FACILITY -> {
                    // TODO шаг 4c: флаг доступности.
                }
                ActionType.SET_FLAG -> {
                    // TD-22-quest-corelib: применяем флаг к PlayerState.flags.
                    val flag = action.key ?: continue
                    playerEngine.updateActive { it.withFlag(flag) }
                }
                ActionType.PUBLISH_EVENT -> {
                    // TODO шаг 4c: маппинг eventType -> GameEvent.
                }
                ActionType.STAT_ACTION -> {
                    // TD-120: d20 roll + multiplier -> questStats
                    val statIdRaw = action.statId ?: continue
                    val statId = org.oncraft.stat.model.StatId(statIdRaw)
                    val multiplier = action.multiplier
                    
                    // Найти StatConfig для текущей activity
                    val activity = registry.get(activeActivity.activityId)
                    val statConfigId = activity?.statConfigId ?: continue
                    val statConfig = statConfigs[statConfigId] ?: continue
                    
                    // Бросок d20 — детерминированно.
                    //
                    // Раньше здесь стоял `Random.Default` с пометкой
                    // «MVP: unseed random». В `corelib` 81 STAT_ACTION,
                    // то есть каждый ход игрока давал другой результат
                    // при воспроизведении — и реплей расходился с записью.
                    // Сид — хеш от (activityId, шаг, statId): те же числа
                    // всегда дают тот же бросок, а разные статы не слипаются.
                    val seedKey = "${activeActivity.activityId}|${activeActivity.currentStepId}|$statIdRaw"
                    val rng = kotlin.random.Random(seedKey.hashCode())
                    val roll = org.oncraft.stat.engine.StatEngine.roll(statId, statConfig.roll, rng)
                    
                    // Дельта = бросок * множитель
                    val deltaAmount = roll.total * multiplier
                    
                    // Применить к questStats
                    val currentVal = activeActivity.questStats[statIdRaw] 
                        ?: statConfig.schema.parameters.find { it.id == statId }?.start ?: 0
                    val newVal = currentVal + deltaAmount
                    
                    val newQuestStats = activeActivity.questStats + (statIdRaw to newVal)
                    val updatedActivity = activeActivity.copy(questStats = newQuestStats)
                    
                    playerEngine.updateActive { playerState ->
                        playerState.copy(
                            activities = playerState.activities.copy(
                                active = playerState.activities.active + (activeActivity.activityId to updatedActivity)
                            )
                        )
                    }
                    
                    System.err.println("[StatAction] Roll d20=${ roll.raw}, bonus=${roll.bonus}, total=${roll.total}, multiplier=$multiplier, delta=$deltaAmount, $statIdRaw: $currentVal → $newVal")
                }
                // TD-121: SET_RESOURCE / ADD_RESOURCE — накапливаем в newQuestStats, применяем один раз
                ActionType.SET_RESOURCE, ActionType.ADD_RESOURCE -> {
                    // Уже обработаны в ресурсном блоке ниже
                }
                // TD-123: NO_SLEEP обрабатывается в ActivityEngine — игнорируем здесь
                ActionType.NO_SLEEP -> {}
                // ACTIVITY Фаза 2: ADVANCE_DAY — тоже движковое действие.
                // День живёт в questStats, а его пишет ActivityEngine — здесь
                // ничего не делаем, иначе день сдвинулся бы дважды.
                // Day advancement is handled by the engine, not the activity slice.
                ActionType.ADVANCE_DAY -> {}
                // ACTIVITY Фаза 5: ролл пишет движок (у него есть activityId
                // и текущий шаг для seed) — здесь не повторяем, иначе значение
                // перетёрлось бы другим seed'ом.
                ActionType.ROLL_RANDOM -> {}
                // TD-22-quest-corelib: quest-actions обрабатываются в engine — игнорируем здесь.
                ActionType.ADD_QUEST_STAT, ActionType.SET_QUEST_MODE, ActionType.ROLL_QUEST_MODE -> {}
            }
        }

        // TD-121: применяем накопленные изменения ресурсов один раз
        if (resourceActions.isNotEmpty()) {
            val newQuestStats: MutableMap<String, Int> = activeActivity.questStats.toMutableMap()
            for (action in resourceActions) {
                when (action.type) {
                ActionType.SET_RESOURCE -> {
                    val rid: String = action.resourceId ?: continue
                    newQuestStats[rid] = action.resourceAmount.coerceIn(0, resourceMax(rid))
                }
                ActionType.ADD_RESOURCE -> {
                    val rid: String = action.resourceId ?: continue
                    val current = newQuestStats[rid] ?: 0
                    newQuestStats[rid] = (current + action.resourceAmount).coerceIn(0, resourceMax(rid))
                }
                    else -> {}
                }
            }
            val updatedActivity = activeActivity.copy(questStats = newQuestStats.toMap())
            playerEngine.updateActive { playerState ->
                playerState.copy(
                    activities = playerState.activities.copy(
                        active = playerState.activities.active + (activeActivity.activityId to updatedActivity)
                    )
                )
            }
        }
    }
}
