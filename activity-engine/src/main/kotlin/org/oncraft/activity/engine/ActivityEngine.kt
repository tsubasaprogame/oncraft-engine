package org.oncraft.activity.engine

import org.oncraft.activity.model.Action
import org.oncraft.activity.model.Activity
import org.oncraft.activity.model.ActivityRegistry
import org.oncraft.activity.model.ActivityState
import org.oncraft.activity.model.ActiveActivity
import org.oncraft.activity.model.ActionType
import org.oncraft.activity.model.Chat
import org.oncraft.activity.model.ChatMessage
import org.oncraft.activity.model.Choice
import org.oncraft.activity.model.Condition
import org.oncraft.activity.model.ConditionType
import org.oncraft.activity.model.FinaleConditionContext
import org.oncraft.activity.model.InputSpec
import org.oncraft.activity.model.Step
import org.oncraft.activity.model.StepPhase
import org.oncraft.activity.model.Reward
import org.oncraft.activity.model.evaluateFinaleCondition
import org.oncraft.event.model.GameEvent
import org.oncraft.stat.engine.StatEngine
import org.oncraft.stat.model.StatId

/**
 * TD-21: движок Activities.
 *
 * Stateless — принимает ActivityState, возвращает обновлённый.
 * НЕ подписывается на EventBus. Вызывающий (Slices) подписывается
 * и вызывает progress() на каждое событие.
 *
 * MVP (шаг 3b-6):
 *  - start/abandon/progress для TALK_TO, KILL, VISIT, WAIT.
 *  - Без actions/rewards — шаг 3c.
 *  - Без ветвлений (choices) — шаг 3d.
 */
/**
 * TD-200: сколько сообщений держим в живом логе.
 * Обрезка теперь по СООБЩЕНИЯМ, а не по строкам.
 */
private const val CHAT_LOG_LIMIT = 60

class ActivityEngine(
    private val registry: ActivityRegistry,
    /**
     * TD-140: конфигурации статов для инициализации `questStats`.
     *
     * Необязательный — тесты движка создают его без реестра статов.
     * Если не передан, движок создаёт `ActiveActivity` с пустой мапой,
     * и инициализацию выполняет вызывающий слой (`ActivitySlices`).
     *
     * **Почему параметр, а не `emptyMap()` внутри:** раньше движок всегда
     * создавал пустую мапу, и корректность зависела от того, что каждый
     * вызывающий помнит о пост-обработке. Один забытый вызов — квест без статов.
     */
    private val statConfigs: Map<String, org.oncraft.stat.model.StatConfig> = emptyMap(),
    /**
     * ACTIVITY Фаза 5 (TD-237): «игрок сейчас в локации X?»
     *
     * Предикат, а не строковое поле в состоянии: мир знает, где игрок
     * (`SystemSession` / `PlayerState`), а `:activity-engine` от мира
     * не зависит и зависеть не должен — иначе сломается `LayerRulesTest`.
     *
     * `null` — проверок локации нет: `CHECK_LOCATION` даёт `false`.
     * Это осознанный дефолт: лучше не пропустить шаг, чем пропустить
     * его в неправильном месте.
     */
    private val locationProvider: ((locationId: String) -> Boolean)? = null,
) {

    companion object {
        // TD-133: жизнь выгорания. Lethal — порог, с которого BURNED_OUT гарантирован.
        //
        // `BURNOUT_CAP` публичный: тот же потолок нужен в `:slices-session`
        // (`ActivitySlices` инициализирует ресурсы). Два одинаковых числа
        // в двух модулях разошлись бы при правке одного из них.
        const val BURNOUT_CAP = 200
        const val BURNOUT_LETHAL = 105
        private const val BURNOUT_PER_NIGHT = 25

        /**
         * ACTIVITY Фаза 2: ключ `questStats` с текущим днём квеста.
         *
         * Живёт в `questStats`, а не отдельным полем `ActiveActivity`: иначе
         * пришлось бы менять формат сейва и мигрировать существующие сейвы.
         * Значение 0 означает «день ещё не объявлен» — тогда UI и резолверы
         * падают обратно на `Step.day`, как до фазы 2.
         */
        const val DAY_KEY = "current_day"

        /**
         * ACTIVITY Фаза 2: пометка «ночь за день N уже симулирована».
         *
         * Без неё два `ADVANCE_DAY` на один и тот же день (или `ADVANCE_DAY`
         * плюс старый путь по `_morning`) симулировали бы ботов дважды —
         * боты бы «жили вдвое быстрее», и баланс квеста разъехался бы
         * незаметно. Храним номер дня, для которого ночь уже прошла.
         */
        const val NIGHT_SIMULATED_KEY = "night_simulated_day"

        /** ACTIVITY Фаза 5: длина недели для `weeklyReset`, в игровых днях. */
        const val DAYS_PER_WEEK = 7

        /**
         * ACTIVITY Фаза 5: статы, которыми владеет движок.
         *
         * `weeklyReset` не должен их трогать: обнуление `current_day`
         * откатило бы календарь квеста назад, и `ADVANCE_DAY` начал бы
         * считать день заново — квест стал бы непроходим по времени.
         */
        val SYSTEM_QUEST_STATS: Set<String> = setOf(DAY_KEY, NIGHT_SIMULATED_KEY)

        /**
         * Префиксы, которые принадлежат `QuestInventory`, а не автору квеста.
         *
         * Инвентарь живёт в тех же `questStats` (`inventory.`, `applied.`, `check.`).
         * Без этого отсечения `ADD_QUEST_STAT("inventory.red_card", 99)`
         * перезаписал бы инвентарь, а `weeklyReset` с этим ключом стёр бы предмет.
         */
        private val RESERVED_QUEST_STAT_PREFIXES: List<String> = listOf(
            org.oncraft.activity.model.QuestInventory.ITEM_PREFIX,
            org.oncraft.activity.model.QuestInventory.APPLIED_PREFIX,
            org.oncraft.activity.model.QuestInventory.CHECK_PREFIX,
        )

        /** Ключ принадлежит инвентарю/кэшу квеста — автору его трогать нельзя. */
        private fun isReservedQuestStatKey(key: String): Boolean =
            RESERVED_QUEST_STAT_PREFIXES.any { key.startsWith(it) }

        /** Потолок ресурса: burnout живёт до 200 (docs/QUESTS.md), остальные — до 100. */
        private fun resourceMax(resourceId: String): Int =
            if (resourceId == "burnout") BURNOUT_CAP else 100
    }

    /**
     * TD-140: начальные значения `questStats` из `statConfig` активности.
     *
     * Без конфига возвращает пустую мапу — поведение до TD-140, чтобы
     * тесты движка, создающие его без реестра статов, работали как раньше.
     */
    private fun initialQuestStats(activity: org.oncraft.activity.model.Activity): Map<String, Int> {
        val configId = activity.statConfigId ?: return emptyMap()
        val config = statConfigs[configId] ?: return emptyMap()
        val stats = mutableMapOf<String, Int>()
        config.schema.parameters.forEach { stats[it.id.raw] = it.start }
        config.resources.resources.forEach { stats[it.id.raw] = it.start }
        return stats
    }

    /**
     * Начать Activity у игрока.
     * Возвращает ActivityState с добавленной ActiveActivity.
     * Если Activity не найдена или уже активна/завершена — state
     * возвращается без изменений.
     *
     * TD-219: если firstStep.condition.type == FLAG_NOT_SET и flag set —
     * начинаем сразу с nextStepId (пропуск пролога).
     */
    fun start(
        activityId: String,
        currentState: ActivityState,
        currentTick: Long,
        playerFlags: Set<String> = emptySet(),
    ): ActivityState {
        if (currentState.isActive(activityId)) return currentState
        val activity = registry.get(activityId) ?: return currentState
        if (!activity.repeatable && currentState.isCompleted(activityId)) {
            return currentState
        }
        // TD-219: пропуск пролога — если tutorial_done, начинаем с d1_morning
        // ВАЖНО: step с FLAG_NOT_SET ДОЛЖЕН иметь nextStepId на корневом уровне.
        // Без него пропуск не сработает (firstStep.nextStepId == null → firstStep.id).
        val firstStep = activity.firstStep
        val startStepId = if (firstStep.condition.type == ConditionType.FLAG_NOT_SET) {
            // Фильтруем пустые строки — они могут попасть из UI (emptySet.contains("") = false,
            // но Set с пустой строкой "" → contains("") = true, что ломает логику).
            val cleanFlags = playerFlags.filter { it.isNotBlank() }
            val flagName = firstStep.condition.flag ?: ""
            val flagSet = cleanFlags.contains(flagName)
            if (flagSet && firstStep.nextStepId != null) firstStep.nextStepId
            else firstStep.id
        } else {
            firstStep.id
        }
        val active = ActiveActivity(
            activityId = activity.id,
            currentStepId = startStepId ?: firstStep.id,
            progress = 0,
            startedAtTick = currentTick,
            registryVersion = activity.version,
            questStats = initialQuestStats(activity),
            botStats = emptyMap(),
        ).let { entered(it, firstStep) }.withVisit(startStepId ?: firstStep.id)
        return currentState.withActive(active)
    }

    /**
     * ACTIVITY Фаза 5: исход мини-игры на текущем шаге.
     *
     * Мини-игра завершилась — шаг переходит дальше и применяет действия
     * соответствующей ветки (`onWin`/`onLose`/`onAbort`).
     *
     * **Почему исход передаётся строкой, а не типом `MinigameOutcome`:**
     * `:activity-engine` не зависит от `:minigame-model` (требование слоёв).
     * Движок квеста не должен знать про конкретные игры — только про факт
     * «игра закончилась так-то».
     *
     * Неизвестный исход — не ошибка: шаг остаётся на месте, вызывающий
     * слой уже сообщил о проблеме. Ронять квест из-за опечатки нельзя.
     *
     * @param outcome `"win"`, `"lose"` или `"abort"`
     */
    fun completeMinigame(
        activityId: String,
        outcome: String,
        currentState: ActivityState,
        currentTick: Long,
        playerId: String,
        playerFlags: Set<String> = emptySet(),
    ): ProgressResult {
        val active = currentState.findActive(activityId)
            ?: return ProgressResult.noChange(currentState)
        val activity = registry.get(activityId)
            ?: return ProgressResult.noChange(currentState)
        val step = activity.stepById(active.currentStepId)
            ?: return ProgressResult.noChange(currentState)
        val ref = step.minigame
            ?: return ProgressResult.noChange(currentState)

        val actions = when (outcome.lowercase()) {
            "win" -> ref.onWin
            "lose" -> ref.onLose
            "abort" -> ref.onAbort
            else -> return ProgressResult.noChange(currentState)
        }

        // Тот же путь, что у обычного завершения шага: разделяем
        // quest- и player-действия, чтобы флаги/статы применились
        // к правильному слою.
        val (questActs, playerActs) = actions.partition {
            it.type == ActionType.ADD_QUEST_STAT || it.type == ActionType.SET_QUEST_MODE ||
            it.type == ActionType.ROLL_QUEST_MODE || it.type == ActionType.STAT_ACTION ||
            it.type == ActionType.SET_RESOURCE || it.type == ActionType.ADD_RESOURCE ||
            it.type == ActionType.NO_SLEEP || it.type == ActionType.ADVANCE_DAY ||
            it.type == ActionType.ROLL_RANDOM
        }
        var state = applyQuestActions(currentState, activityId, questActs, playerId, currentTick)

        val stepFlags = actions
            .filter { it.type == ActionType.SET_FLAG }
            .mapNotNull { it.key }
        val fresh = state.active[activityId] ?: active
        val nextStepId = resolveNextStepId(step, fresh, playerFlags + stepFlags, null)
            ?: step.nextStepId

        val events = mutableListOf<GameEvent>()
        if (nextStepId != null) {
            val target = state.active[activityId] ?: active
            state = state.withActive(
                entered(
                    target.copy(currentStepId = nextStepId, progress = 0),
                    activity.stepById(nextStepId),
                ).withVisit(nextStepId),
            )
            events += ActivityEventFactory.stepCompleted(
                playerId = playerId,
                activityId = activityId,
                stepId = step.id,
                nextStepId = nextStepId,
            )
        } else {
            state = if (activity.returnToGiver) {
                state.markReadyToTurnIn(activityId)
            } else {
                state.withCompleted(activityId)
            }
            events += ActivityEventFactory.completed(
                playerId = playerId,
                activity = activity,
                reward = activity.reward,
            )
        }

        return ProgressResult(
            newState = state,
            publishedEvents = events,
            pendingActions = playerActs.filter { it.type == ActionType.SET_FLAG },
            pendingRewards = emptyList(),
            advanced = true,
        )
    }

    /**
     * Отменить Activity. Удаляет из active.
     */
    fun abandon(
        activityId: String,
        currentState: ActivityState,
    ): ActivityState = currentState.withoutActive(activityId)

    /**
     * ACTIVITY Фаза 5: принять ввод игрока на текущем шаге.
     *
     * Возвращает обновлённое состояние или **исходное без изменений**,
     * если шаг не ждёт ввода или значение не прошло [InputSpec.normalize]
     * (например, буквы в числовом поле). Тишина здесь допустима: игрок
     * видит поле ввода, неверный символ — это UX-фидбек, а не ошибка квеста.
     *
     * Значение кладётся в `questStats` (numeric) или `stringStats` (текст).
     * Само сравнение с ожидаемым делает `StringEquals`/`StatBetween`
     * в условиях — движок не знает, «правильный» ли это пароль.
     */
    fun submitInput(
        activityId: String,
        rawValue: String,
        currentState: ActivityState,
    ): ActivityState {
        val active = currentState.findActive(activityId) ?: return currentState
        val activity = registry.get(activityId) ?: return currentState
        val step = activity.stepById(active.currentStepId) ?: return currentState
        val spec = step.input ?: return currentState

        val normalized = spec.normalize(rawValue) ?: return currentState

        val updated = if (spec.numeric) {
            val number = normalized.toIntOrNull() ?: return currentState
            active.copy(questStats = active.questStats + (spec.stat to number))
        } else {
            active.withStringStat(spec.stat, normalized)
        }
        return currentState.withActive(updated)
    }

    /**
     * Игрок выбрал choice в активном step.
     *
     * Найти активную Activity, её currentStep, Choice по choiceId.
     * Перевести на choice.nextStepId (или завершить, если null).
     */
    fun chooseStep(
        activityId: String,
        choiceId: String,
        currentState: ActivityState,
        currentTick: Long,
        playerId: String,
        playerFlags: Set<String> = emptySet(),
        itemHeldProvider: ((String, String) -> Boolean)? = null,
        visitedStepsProvider: ((String) -> Boolean)? = null,
    ): ProgressResult {
        val active = currentState.findActive(activityId)
            ?: return ProgressResult.noChange(currentState)
        val activity = registry.get(activityId)
            ?: return ProgressResult.noChange(currentState)
        val step = activity.stepById(active.currentStepId)
            ?: return ProgressResult.noChange(currentState)
        if (!step.hasChoices) return ProgressResult.noChange(currentState)
        val choice = step.choiceById(choiceId)
            ?: return ProgressResult.noChange(currentState)

        // ACTIVITY Фаза 5: заблокированный выбор не применяется.
        //
        // Проверка именно здесь, а не только в UI: choiceId приходит
        // из клиента (и в будущем — из сета), то есть недоверенный.
        // Скрыть кнопку недостаточно — прямой вызов обязан быть отвергнут.
        if (!isChoiceAvailable(
                activity,
                active,
                choice,
                playerFlags,
                itemHeldProvider,
                visitedStepsProvider,
            )
        ) {
            return ProgressResult.noChange(currentState)
        }

        val nextStepId = choice.nextStepId

        val events = mutableListOf<GameEvent>()
        val actions = mutableListOf<Action>()
        val rewards = mutableListOf<Reward>()

        // TD-124: применяем choice.onComplete (quest-actions → ActivityState).
        // Действия сна (NO_SLEEP, STAT_ACTION и т.д.) висят на кнопках — choice.onComplete,
        // а не на step.onComplete (который пуст для шагов со choices).
        // TD-22-quest-corelib: quest-actions живут В ДВУХ местах — на Step.onComplete
        // (напр. ROLL_QUEST_MODE на d1_morning) и на Choice.onComplete. Собираем оба.
        // Раньше step.onComplete в chooseStep игнорировался — флаг оставался в {}.
        val (questActs, playerActs) = (step.onComplete + choice.onComplete).partition {
            it.type == ActionType.ADD_QUEST_STAT || it.type == ActionType.SET_QUEST_MODE ||
            it.type == ActionType.ROLL_QUEST_MODE || it.type == ActionType.STAT_ACTION ||
            it.type == ActionType.SET_RESOURCE || it.type == ActionType.ADD_RESOURCE ||
            it.type == ActionType.NO_SLEEP || it.type == ActionType.ADVANCE_DAY ||
            it.type == ActionType.ROLL_RANDOM
        }
        // TD-219: SET_FLAG — player-action (обработка в UI-слое через PlayerState.flags)
        actions += step.onComplete.filter { it.type == ActionType.SET_FLAG }
        actions += choice.onComplete.filter { it.type == ActionType.SET_FLAG }
        var state = applyQuestActions(currentState, activityId, questActs, playerId, currentTick)
        // TD-124: боты реагируют на действие игрока (только с шансом 15%).
        //
        // Реакция — часть состояния: `chatLog` сохраняется и попадает в реплей.
        // Поэтому шанс тоже должен быть детерминированным, иначе при
        // воспроизведении боты скажут другое (или промолчат).
        val reactionRng = kotlin.random.Random(
            "${activityId}|${step.id}|$choiceId".hashCode(),
        )
        if (reactionRng.nextInt(100) < 15) {
            val botReactions = generateBotReactionToAction(choiceId, step.day)
            if (botReactions.isNotEmpty()) {
                val freshActive = state.active[activityId] ?: active
                state = state.withActive(freshActive.copy(
                    chatLog = (freshActive.chatLog + botReactions).takeLast(CHAT_LOG_LIMIT)
                ))
            }
        }
        // TD-128: мгновенная смерть при Выгорании > 100
        state = checkBurnoutDeath(state, activityId, activity)
        actions += playerActs
        events += ActivityEventFactory.stepCompleted(
            playerId = playerId,
            activityId = activityId,
            stepId = step.id,
            nextStepId = choice.nextStepId,
        )

        state = if (choice.nextStepId == null) {
            // TD-21.6: терминальный выбор.
            if (activity.returnToGiver) {
                state.markReadyToTurnIn(activityId)
            } else {
                rewards += activity.reward
                events += ActivityEventFactory.completed(
                    playerId = playerId,
                    activity = activity,
                    reward = activity.reward,
                )
                state.withCompleted(activityId)
            }
        } else {
            // TD-22-quest-corelib: берём СВЕЖИЙ active из state,
            // а не старый из currentState. Иначе questMode/questStats теряются.
            val freshActive = state.active[activityId] ?: active
            var nextStepId = choice.nextStepId!!

            // TD-123: пропускаем вечер, если провалили ролл без сна (can_do_evening == 0 в questStats)
            if (nextStepId.contains("_evening")) {
                val canDoEvening = freshActive.questStats["can_do_evening"] ?: 1
                if (canDoEvening == 0) {
                    nextStepId = nextStepId.replace("_evening", "_night")
                }
            }

            // ACTIVITY Фаза 2: день теперь определяют данные, а не имя шага.
            //
            // 1. Если шаг объявил `ADVANCE_DAY` — день уже лежит в
            //    questStats["current_day"] (applyQuestActions выше), и
            //    симулируем ночь ровно один раз на этот день.
            // 2. Если нет — работает старый путь по `_morning`:
            //    8 активностей в контенте не имеют ADVANCE_DAY.
            val freshStep = activity.stepById(nextStepId)
            val declaredDay = (state.active[activityId] ?: freshActive)
                .questStats[DAY_KEY] ?: 0
            val legacyDay = freshStep?.day ?: 0
            val isMorningTransition = nextStepId.contains("_morning")

            val targetDay = if (declaredDay > 0) {
                declaredDay
            } else if (isMorningTransition && legacyDay > 1) {
                legacyDay
            } else {
                0
            }

            val currentActive = state.active[activityId] ?: freshActive
            val (updatedBotStats, updatedQuestStats, updatedChatLog) =
                simulateNightOnce(currentActive, targetDay)

            state.withActive(
                entered(
                    freshActive.copy(
                        currentStepId = nextStepId,
                        progress = 0,
                        botStats = updatedBotStats,
                        questStats = updatedQuestStats,
                        chatLog = updatedChatLog,
                    ),
                    activity.stepById(nextStepId),
                ).withVisit(nextStepId),
            )
        }

        return ProgressResult(
            newState = state,
            publishedEvents = events,
            pendingActions = actions,
            pendingRewards = rewards,
            advanced = true,
        )
    }

    /**
     * Обработать событие. Продвинуть все активные Activity, чьи
     * текущие шаги матчатся на событие.
     */
    fun progress(
        event: GameEvent,
        currentState: ActivityState,
        currentTick: Long,
        playerId: String,
        itemChecker: ItemChecker = ItemChecker.NONE,
        // ACTIVITY Фаза 5: нужны для `Step.nextCondition`; без них условие
        // с FlagSet/ItemHeld всегда давало бы false и квест встал бы на шаге.
        playerFlags: Set<String> = emptySet(),
        itemHeldProvider: ((String, String) -> Boolean)? = null,
    ): ProgressResult {
        var state = currentState
        var advanced = false

        val allActions = mutableListOf<Action>()
        val allRewards = mutableListOf<Reward>()
        val allEvents = mutableListOf<GameEvent>()

        // Пройти по всем активным Activity. Снимок map — на случай
        // мутации внутри.
        val activeSnapshot = state.active.toMap()
        for ((activityId, active) in activeSnapshot) {
            val activity = registry.get(activityId) ?: continue
            // ACTIVITY Фаза 5: флаг «остановились на месте» —declared на уровне
            // итерации, потому что используется и внутри ветки завершения шага,
            // и при выставлении `advanced` после неё.
            var isStalled = false
            val step = activity.stepById(active.currentStepId) ?: continue
            val matched = matchCondition(step.condition, event, itemChecker) ||
                conditionHoldsNow(step.condition, active)
            if (!matched) continue

            // Прогресс: для KILL — инкремент, для остальных — сразу.
            val newProgress = if (step.condition.type == ConditionType.KILL) {
                active.progress + 1
            } else {
                active.progress + 1
            }

            // Достигнут ли count (для KILL)?
            val requiredCount = if (step.condition.type == ConditionType.KILL) {
                step.condition.count.coerceAtLeast(1)
            } else {
                1
            }

            if (newProgress >= requiredCount) {
                // Шаг завершён. Собрать onComplete.
                // TD-22-quest-corelib: разделяем quest-actions и player-actions.
                val (questActs, playerActs) = step.onComplete.partition {
                    it.type == ActionType.ADD_QUEST_STAT || it.type == ActionType.SET_QUEST_MODE ||
                    it.type == ActionType.ROLL_QUEST_MODE || it.type == ActionType.STAT_ACTION ||
                    it.type == ActionType.SET_RESOURCE || it.type == ActionType.ADD_RESOURCE ||
                    it.type == ActionType.NO_SLEEP || it.type == ActionType.ADVANCE_DAY ||
                    it.type == ActionType.ROLL_RANDOM
                }
                // TD-219: SET_FLAG — player-action (обработка в UI-слое через PlayerState.flags)
                val stepFlags = step.onComplete
                    .filter { it.type == ActionType.SET_FLAG }
                    .mapNotNull { it.key }
                allActions += step.onComplete.filter { it.type == ActionType.SET_FLAG }
                state = applyQuestActions(state, activityId, questActs, playerId, currentTick)
                // ACTIVITY Фаза 5: `nextCondition` считается с учётом флагов,
                // поставленных самим step.onComplete. Флаги живут в PlayerState
                // и применяются слоем игрока ПОСЛЕ движка, поэтому без этой
                // строки условие того же шага их бы не увидело — типичная
                // ловушка «условие читает то, что ещё не записано».
                val effectiveFlags = playerFlags + stepFlags
                // TD-128: мгновенная смерть при Выгорании > 100
                state = checkBurnoutDeath(state, activityId, activity)
                // ACTIVITY Фаза 5: условие считается на СВЕЖЕМ состоянии —
                // уже после onComplete, иначе флаг, поставленный самим
                // шагом, был бы невиден.
                val isTerminalStep = step.nextStepId == null && step.nextCondition == null
                val freshForTransition = state.active[activityId] ?: active
                val nextStepId = if (isTerminalStep) null
                else resolveNextStepId(step, freshForTransition, effectiveFlags, itemHeldProvider)
                if (nextStepId == null && isTerminalStep) {
                    // TD-21.6: терминальный шаг.
                    state = if (activity.returnToGiver) {
                        state.markReadyToTurnIn(activityId)
                    } else {
                        state.withCompleted(activityId)
                    }
                } else if (nextStepId != null) {
                    // ACTIVITY Фаза 2: шаг мог объявить ADVANCE_DAY — тогда
                    // день уже в questStats, и ночь надо симулировать здесь же.
                    // Без этого день бы менялся через событие (KILL/VISIT),
                    // а боты бы оставались в прошлом дне — расхождение
                    // между "какой день у игрока" и "какой у ботов".
                    val afterActions = state.active[activityId] ?: active
                    val declaredDay = afterActions.questStats[DAY_KEY] ?: 0
                    val legacyStep = activity.stepById(nextStepId)
                    val isMorning = nextStepId.contains("_morning")
                    val targetDay = if (declaredDay > 0) {
                        declaredDay
                    } else if (isMorning && (legacyStep?.day ?: 0) > 1) {
                        legacyStep!!.day
                    } else {
                        0
                    }
                    val (botStats, questStats, chatLog) =
                        simulateNightOnce(afterActions, targetDay)
                    state = state.withActive(
                        entered(
                            afterActions.copy(
                                currentStepId = nextStepId,
                                progress = 0,
                                botStats = botStats,
                                questStats = questStats,
                                chatLog = chatLog,
                            ),
                            activity.stepById(nextStepId),
                        ).withVisit(nextStepId),
                    )
                }
                // иначе: условие ложно без nextOnFalse — квест встаёт на месте,
                // состояние не трогаем.
                // ACTIVITY Фаза 5: ложное условие без nextOnFalse — это ОСТАНОВКА,
                // а не терминал. Квест не завершается и не сдаётся: шаг просто
                // ждёт следующего события, когда условие станет истинным.
                val isStalledLocal = nextStepId == null && !isTerminalStep
                isStalled = isStalledLocal
                allActions += playerActs
                // stepCompleted — только если есть следующий шаг.
                // Для терминального — только completed/readyToTurnIn.
                if (nextStepId != null) {
                    allEvents += ActivityEventFactory.stepCompleted(
                        playerId = playerId,
                        activityId = activityId,
                        stepId = step.id,
                        nextStepId = nextStepId,
                    )
                }
                if (nextStepId == null && !isStalled) {
                    if (activity.returnToGiver) {
                        // TD-21.6: событие "готово к сдаче", без reward.
                        allEvents += ActivityEventFactory.readyToTurnIn(
                            playerId = playerId,
                            activityId = activityId,
                            giverId = activity.turnInFacilityId
                                ?: activity.turnInDialogueId,
                        )
                    } else {
                        // Auto-complete (как было).
                        allRewards += activity.reward
                        allEvents += ActivityEventFactory.completed(
                            playerId = playerId,
                            activity = activity,
                            reward = activity.reward,
                        )
                    }
                }
            } else {
                state = state.withActive(active.copy(progress = newProgress))
            }
            // ACTIVITY Фаза 5: `advanced` означает «состояние шага изменилось».
            // При остановке (ложное nextCondition без nextOnFalse) мы сознательно
            // остаёмся на месте — сообщать о продвижении нельзя, иначе
            // вызывающий опубликует StepChanged, которого не было.
            advanced = !isStalled
        }

        return ProgressResult(
            newState = state,
            publishedEvents = allEvents,
            pendingActions = allActions,
            pendingRewards = allRewards,
            advanced = advanced,
        )
    }

    /**
     * TD-21.6: сдать Activity выдающему.
     *
     * Проверяет, что Activity активна и готова к сдаче.
     * Применяет reward, завершает Activity, публикует completed.
     *
     * Возвращает ProgressResult с:
     *  - newState: с withCompleted
     *  - pendingRewards: reward этой Activity
     *  - publishedEvents: ActivityCompletedEvent
     *  - advanced: true если сдача прошла
     */
    fun turnIn(
        activityId: String,
        currentState: ActivityState,
        playerId: String,
    ): ProgressResult {
        val active = currentState.findActive(activityId)
            ?: return ProgressResult.noChange(currentState)
        if (!active.readyToTurnIn) {
            return ProgressResult.noChange(currentState)
        }
        val activity = registry.get(activityId)
            ?: return ProgressResult.noChange(currentState)

        val newState = currentState.withCompleted(activityId)
        val event = ActivityEventFactory.completed(
            playerId = playerId,
            activity = activity,
            reward = activity.reward,
        )

        return ProgressResult(
            newState = newState,
            publishedEvents = listOf(event),
            pendingActions = emptyList(),
            pendingRewards = listOf(activity.reward),
            advanced = true,
        )
    }

    /**
     * TD-21.2: строковый ключ события для матчинга Activity.eventKind.
     * Используется для source=EVENT activities.
     */
    private fun eventKindOf(event: org.oncraft.event.model.GameEvent): String? =
        when (event) {
            is org.oncraft.event.model.ShipKilledEvent -> "ship_killed"
            is org.oncraft.event.model.WorldEventOccurredEvent -> event.eventKind
            is org.oncraft.event.model.SystemJumpedEvent -> "system_jumped"
            is org.oncraft.event.model.PlanetLandedEvent -> "planet_landed"
            else -> null
        }

    /**
     * TD-21.2: матчит ли activity событие-триггер.
     * - PLANET: activity.planetId == PlanetLandedEvent.planetId.
     * - EVENT: activity.eventKind == eventKindOf(event) + (для kill-подобных)
     *   shooterId == playerId + (если задан eventFactionId) targetFaction match.
     * Не проверяет active/completed — это делает вызывающий (ActivitySlices.acceptLocked).
     *
     * TD-21.2-fix: playerId добавлен как параметр для фильтрации "убийца = игрок".
     * Движок остаётся stateless (не хранит playerId в конструкторе).
     */
    fun matchesTrigger(
        activity: Activity,
        event: org.oncraft.event.model.GameEvent,
        playerId: String,
    ): Boolean {
        return when (activity.source) {
            org.oncraft.activity.model.ActivitySource.PLANET -> {
                activity.planetId != null &&
                    event is org.oncraft.event.model.PlanetLandedEvent &&
                    event.planetId == activity.planetId
            }
            org.oncraft.activity.model.ActivitySource.EVENT -> {
                if (activity.eventKind == null) return false
                if (eventKindOf(event) != activity.eventKind) return false

                // TD-21.2-fix: для kill-подобных событий — только убийца = игрок.
                if (event is org.oncraft.event.model.ShipKilledEvent) {
                    if (event.shooterId != playerId) return false
                    if (activity.eventFactionId != null &&
                        event.targetFaction != activity.eventFactionId
                    ) {
                        return false
                    }
                }
                true
            }
            else -> false
        }
    }

    /**
     * ACTIVITY Фаза 5: доступен ли выбор игроку прямо сейчас.
     *
     * Чистая функция: состояние берётся из `active` + `playerFlags`,
     * никаких внешних эффектов. Одно и то же значение должны получать
     * и UI (что рисовать), и движок (что применять) — иначе игрок
     * увидит доступную кнопку, а нажатие молча не сработает.
     *
     * `condition == null` → доступен всегда. Это важно: старый контент
     * (весь `corelib.json`) идёт по этому пути, поведение не меняется.
     *
     * @param itemHeldProvider без него `ItemHeld` даёт `false`
     *   (лучше заблокировать выбор, чем открыть по ложному «предмет есть»)
     * @param visitedStepsProvider без него `StepVisited` даёт `false`
     */
    fun isChoiceAvailable(
        activity: Activity,
        active: ActiveActivity,
        choice: Choice,
        playerFlags: Set<String> = emptySet(),
        itemHeldProvider: ((String, String) -> Boolean)? = null,
        visitedStepsProvider: ((String) -> Boolean)? = null,
    ): Boolean {
        val condition = choice.condition ?: return true
        // `FinaleCondition.StepVisited` без провайдера всегда false — это
        // осознанный дефолт для фильтра, но для выбора он означал бы
        // «условие на посещение блокирует выбор всегда». Поэтому если
        // провайдер не передали, читаем счётчик прямо из `active`:
        // для этого типа условия данные уже под рукой.
        val effectiveVisited = visitedStepsProvider
            ?: { stepId -> active.visitCount(stepId) > 0 }
        val ctx = FinaleConditionContext(
            questStats = active.questStats,
            stringStats = active.stringStats,
            playerFlags = playerFlags.filter { it.isNotBlank() }.toSet(),
            currentStepId = active.currentStepId,
            questId = activity.id,
            day = active.questStats["day"] ?: active.questStats[DAY_KEY] ?: 0,
            itemHeldProvider = itemHeldProvider,
            visitedStepsProvider = effectiveVisited,
        )
        return evaluateFinaleCondition(condition, ctx)
    }

    /**
     * Матчит ли condition на событие.
     * MVP: TALK_TO, KILL, VISIT, WAIT, DELIVER.
     * CHOICE — через chooseStep().
     */
    private fun matchCondition(
        condition: Condition,
        event: GameEvent,
        itemChecker: ItemChecker,
    ): Boolean {
        return when (condition.type) {
            ConditionType.TALK_TO -> matchTalkTo(condition, event)
            ConditionType.KILL -> matchKill(condition, event)
            ConditionType.VISIT -> matchVisit(condition, event)
            ConditionType.WAIT -> matchWait(condition, event)
            ConditionType.DELIVER -> matchDeliver(condition, event, itemChecker)
            ConditionType.CHOICE -> false  // CHOICE продвигается через chooseStep()
            ConditionType.FLAG_NOT_SET -> false  // FLAG_NOT_SET обрабатывается в start()
            // ACTIVITY Фаза 5: зависит от счётчика посещений, а не от события.
            // Оценивается в `conditionHoldsNow`, не здесь: счётчик — часть
            // состояния Activity, а не приходящего GameEvent.
            ConditionType.STEP_VISITED -> false
            // ACTIVITY Фаза 5 (TD-237): проверяется event'ом (вход в локацию),
            // плюс отдельно как «где я сейчас» в `conditionHoldsNow`.
            ConditionType.CHECK_LOCATION -> false
        }
    }

    /**
     * ACTIVITY Фаза 5: выполняется ли условие шага **на текущем состоянии**,
     * безотносительно к событию.
     *
     * Отдельно от [matchCondition] потому, что часть условий (сейчас только
     * `STEP_VISITED`) не привязана к событию вообще: она читает счётчик
     * посещений из [ActiveActivity]. Смешивать их в одном `when` значило бы
     * протаскивать `ActiveActivity` в функции, которым он не нужен.
     *
     * Условия, зависящие от события, здесь дают `false` — их обрабатывает
     * [matchCondition]. Так две ветки не дублируют друг друга.
     */
    private fun conditionHoldsNow(condition: Condition, active: ActiveActivity): Boolean =
        when (condition.type) {
            ConditionType.STEP_VISITED -> {
                val stepId = condition.visitedStepId ?: return false
                condition.visitCountMatches(active.visitCount(stepId))
            }
            // ACTIVITY Фаза 5 (TD-237): «игрок здесь сейчас».
            // Без резолвера локации всегда false — лучше не пропустить шаг,
            // чем пропустить его в неправильном месте.
            ConditionType.CHECK_LOCATION -> {
                val wanted = condition.locationId ?: return false
                locationProvider?.invoke(wanted) ?: false
            }
            else -> false
        }

    /**
     * ACTIVITY Фаза 5: выполняется ли условие шага на текущем состоянии,
     * безотносительно к событию.
     *
     * Публичная — для UI и валидатора: им нужно знать, «активен ли шаг
     * прямо сейчас», не эмулируя событие.
     */
    fun isStepConditionMet(activity: Activity, active: ActiveActivity): Boolean {
        val step = activity.stepById(active.currentStepId) ?: return false
        return conditionHoldsNow(step.condition, active)
    }

    /**
     * ACTIVITY Фаза 4b: пройден ли барьер `sync`-шага.
     *
     * **Единственная** точка ответа на вопрос «можно ли идти дальше»
     * для точек сбора. Второй способ означал бы два источника правды
     * для одного решения.
     *
     * Соло даёт `true` без обращения к группе: у одиночного игрока
     * группа не создаётся вообще.
     *
     * @param group состояние группы или `null` в соло
     * @param elapsedTicks сколько тиков уже стоим на шаге
     * @param idlePlayerIds кто простаивал — для политики `WAIT_WITH_KICK`
     */
    fun isSyncSatisfied(
        activity: Activity,
        active: ActiveActivity,
        group: org.oncraft.activity.model.GroupActivity? = null,
        acceptedPlayers: Set<String> = emptySet(),
        elapsedTicks: Int = 0,
        idlePlayerIds: Set<String> = emptySet(),
    ): Boolean {
        val step = activity.stepById(active.currentStepId) ?: return true
        if (!step.isSyncPoint) return true

        // Соло: барьера нет — тот же контракт, что в `syncSatisfied`.
        if (group == null || group.isSolo) return true

        val accepted = acceptedPlayers.ifEmpty { group.boards.keys }
        if (accepted.isEmpty()) return true

        val arrived = group.arrivalsAt(step.id).count { it in accepted }
        return step.syncSatisfied(
            arrived = arrived,
            accepted = accepted.size,
            elapsedTicks = elapsedTicks,
            idlePlayerIds = idlePlayerIds,
        )
    }

    /**
     * ACTIVITY Фаза 5: куда ведёт условный автопереход шага.
     *
     * Возвращает `null`, если условие ложно и `nextOnFalse` не задан —
     * тогда шаг не продвигается.
     *
     * **Семантика `null`:**
     *  - нет `nextCondition` → безусловный `nextStepId` (старое поведение);
     *  - есть `nextCondition` → `nextStepId` при true, `nextOnFalse` при false;
     *  - `nextOnFalse == null` при false → `null` зна**чит «остаться на шаге».
     *
     * Двойной смысл `null` (терминал или стоп) разведён именно тем, что
     * вызывающий смотрит на `step.nextStepId == null && step.nextCondition == null`
     * для терминала — а не на результат этой функции.
     */
    fun resolveNextStepId(
        step: Step,
        active: ActiveActivity,
        playerFlags: Set<String> = emptySet(),
        itemHeldProvider: ((String, String) -> Boolean)? = null,
    ): String? {
        val condition = step.nextCondition ?: return step.nextStepId
        val effectiveVisited: (String) -> Boolean =
            { stepId -> active.visitCount(stepId) > 0 }
        val ctx = FinaleConditionContext(
            questStats = active.questStats,
            stringStats = active.stringStats,
            playerFlags = playerFlags.filter { it.isNotBlank() }.toSet(),
            currentStepId = active.currentStepId,
            questId = active.activityId,
            day = active.questStats["day"] ?: active.questStats[DAY_KEY] ?: 0,
            itemHeldProvider = itemHeldProvider,
            visitedStepsProvider = effectiveVisited,
        )
        return if (evaluateFinaleCondition(condition, ctx)) step.nextStepId
        else step.nextOnFalse
    }

    private fun matchTalkTo(condition: Condition, event: GameEvent): Boolean {
        if (event !is org.oncraft.event.model.DialogueCompletedEvent) return false
        val npcMatch = condition.npcId == null || condition.npcId == event.npcId
        val dialogueMatch = condition.dialogueId == null ||
            condition.dialogueId == event.dialogueId
        return npcMatch && dialogueMatch
    }

    private fun matchKill(condition: Condition, event: GameEvent): Boolean {
        if (event !is org.oncraft.event.model.ShipKilledEvent) return false
        val factionMatch = condition.factionId == null ||
            condition.factionId == event.targetFaction
        return factionMatch
    }

    private fun matchVisit(condition: Condition, event: GameEvent): Boolean {
        // Facility
        if (event is org.oncraft.event.model.FacilityEnteredEvent) {
            if (condition.facilityId != null && condition.facilityId == event.facilityId) {
                return true
            }
            if (condition.planetId != null && condition.planetId == event.planetId) {
                return true
            }
        }
        // Planet landing
        val landedPlanetId = when (event) {
            is org.oncraft.event.model.PlanetLandedEvent -> event.planetId
            is org.oncraft.event.model.LandingCompletedEvent -> event.planetId
            else -> null
        }
        if (condition.planetId != null && condition.planetId == landedPlanetId) {
            return true
        }
        // System jump
        if (event is org.oncraft.event.model.SystemJumpedEvent) {
            if (condition.systemId != null && condition.systemId == event.toSystemId) {
                return true
            }
        }
        return false
    }

    private fun matchWait(condition: Condition, event: GameEvent): Boolean {
        // WAIT: срабатывает на TimeHourPassed каждый tick.
        // Здесь MVP: condition.ticks пока не используется.
        // Просто завершается при первом TimeHourPassed.
        // Правильно: сравнить (currentTick - startedAtTick) >= ticks.
        // Но engine stateless — не знает startedAtTick здесь.
        // См. Progress для WAIT в шаге 3d.
        return event is org.oncraft.event.model.TimeHourPassedEvent
    }

    private fun matchDeliver(
        condition: Condition,
        event: GameEvent,
        itemChecker: ItemChecker,
    ): Boolean {
        // DELIVER — игрок доставил предмет в facility.
        // Триггер: FacilityEnteredEvent.
        if (event !is org.oncraft.event.model.FacilityEnteredEvent) return false
        if (condition.facilityId != null && condition.facilityId != event.facilityId) {
            return false
        }
        val itemId = condition.itemId ?: return false
        val count = condition.count.coerceAtLeast(1)
        return itemChecker.hasItem(itemId, count)
    }

    // === TD-22-quest-corelib: quest-stats в ActivityState ===

    /**
     * ACTIVITY Фаза 2: симулировать ночь один раз на день.
     *
     * Боты «живут» между днями: спят, торгуют, болтают. Симулировать это
     * дважды за один день нельзя — за пять дней NPC прошли бы десять ночей.
     * Поэтому пишем в `questStats[NIGHT_SIMULATED_KEY]` номер дня, для
     * которого ночь уже прошла, и второй вызов для того же дня ничего не делает.
     *
     * Если день ещё не объявлен (0) — ничего не делаем: нечего симулировать.
     *
     * @return тройка (botStats, questStats, chatLog) после симуляции
     */
    private fun simulateNightOnce(
        active: org.oncraft.activity.model.ActiveActivity,
        day: Int,
    ): Triple<Map<String, Map<String, Int>>, Map<String, Int>, List<ChatMessage>> {
        val alreadyDone = active.questStats[NIGHT_SIMULATED_KEY] ?: 0
        if (day <= 0 || day <= alreadyDone) {
            return Triple(active.botStats, active.questStats, active.chatLog)
        }
        val botStats = simulateBotNight(active.botStats, day)
        val (questStats, msgs) = simulateBotActions(active.questStats, day, active.chatLog)
        val banter = chatBotBanter(day)
        val chatLog = (active.chatLog + msgs + banter).takeLast(CHAT_LOG_LIMIT)
        return Triple(
            botStats,
            questStats + (NIGHT_SIMULATED_KEY to day),
            chatLog,
        )
    }

    /**
     * TD-124: симуляция ботов при переходе на утро нового дня.
     *
     * Применяет quest-actions (ADD_QUEST_STAT, SET_QUEST_MODE) к ActivityState.
     * Эти действия мутируют состояние ActiveActivity, а не PlayerState.
     * Возвращает обновлённый ActivityState.
     */
    private fun applyQuestActions(
        state: ActivityState,
        activityId: String,
        actions: List<Action>,
        playerId: String,
        currentTick: Long = 0L,
    ): ActivityState {
        var s = state
        val initialActive = s.active[activityId] ?: return state
        // ACTIVITY Фаза 5: механики читаются из реестра, а не из параметра —
        // сигнатура уже длинная, а реестр здесь доступен.
        val questActivity = registry.get(activityId)
        // Накопление дельт в мутабельную копию questStats
        val newQuestStats = initialActive.questStats.toMutableMap()
        // TD-123: сообщение о результате NO_SLEEP (отдельно от questStats)
        var noSleepMessage: String? = null

        for (qa in actions) {
            when (qa.type) {
                ActionType.ADD_QUEST_STAT -> {
                    val key = qa.key ?: continue
                    // Защита инвентаря квеста: `QuestInventory` держит предметы
                    // и маркеры в тех же `questStats` под префиксами. Авторский
                    // стат с таким именем перезаписал бы инвентарь — и предмет
                    // бесследно исчез бы. Молча пропускаем, как системные статы.
                    if (isReservedQuestStatKey(key)) continue
                    val delta = qa.amount.toInt()
                    val cur = newQuestStats[key] ?: 0
                    newQuestStats[key] = (cur + delta).coerceAtLeast(0)
                }
                ActionType.SET_QUEST_MODE -> {
                    val mode = qa.value ?: continue
                    s = s.withActive(s.active[activityId]?.copy(questMode = mode) ?: continue)
                }
                ActionType.ROLL_QUEST_MODE -> {
                    val active = s.active[activityId] ?: continue
                    // Если уже роллили — не перекатываем (save-friendly).
                    if (active.questMode != null) continue
                    // Детерминированный ролл: реплей должен давать тот же режим.
                    // Раньше здесь стоял `Random.nextInt` — при воспроизведении
                    // один и тот же квест получал «lies» вместо «truth».
                    val roll = seededRoll1to20(activityId, active.currentStepId, "mode")
                    val mode = if (roll <= 10) "lies" else "truth"
                    s = s.withActive(active.copy(questMode = mode))
                }
                ActionType.STAT_ACTION -> {
                    val statId = qa.statId ?: continue
                    if (isReservedQuestStatKey(statId)) continue
                    val multiplier = qa.multiplier
                    // d20 roll с бонусами — тоже детерминированно.
                    val rollRaw = seededRoll1to20(
                        activityId,
                        s.active[activityId]?.currentStepId,
                        statId,
                    )
                    val bonus = when {
                        rollRaw <= 2 -> -5       // крит. провал
                        rollRaw >= 19 -> 25      // крит. успех
                        else -> 8 + (rollRaw - 2) * 10 / 17  // ~8..18
                    }
                    var deltaAmount = bonus * multiplier

                    // TD-127: половинное действие (Поздно) — делим эффект пополам
                    val isHalf = newQuestStats["is_half_action"] == 1
                    if (isHalf) {
                        deltaAmount /= 2
                    }

                    // Берём из накопленной мапы — если 2 действия на один стат, они сложатся
                    val currentVal = newQuestStats[statId] ?: 15
                    newQuestStats[statId] = (currentVal + deltaAmount).coerceAtLeast(0)
                }
                ActionType.SET_RESOURCE -> {
                    val resourceId = qa.resourceId ?: continue
                    if (isReservedQuestStatKey(resourceId)) continue
                    val value = qa.resourceAmount.coerceIn(0, resourceMax(resourceId))
                    newQuestStats[resourceId] = value
                }
                ActionType.ADD_RESOURCE -> {
                    val resourceId = qa.resourceId ?: continue
                    if (isReservedQuestStatKey(resourceId)) continue
                    val current = newQuestStats[resourceId] ?: 0
                    newQuestStats[resourceId] = (current + qa.resourceAmount).coerceIn(0, resourceMax(resourceId))
                }
                ActionType.NO_SLEEP -> {
                    // ACTIVITY Фаза 5: квест может выключить сон и выгорание.
                    // Иначе NO_SLEEP писал бы burnout напрямую, минуя конфиг,
                    // и детектив с одним инвентарём выгорал бы, хотя
                    // выгорание ему не нужно вовсе.
                    if (questActivity?.mechanics?.sleepEnabled == false) {
                        noSleepMessage = null
                        continue
                    }
                    // TD-123: жёсткий фикс — 105 выгорания при >3 ночей.
                    // TD-133: счётчик ночей живёт в questStats["no_sleep_nights"] и
                    // должен читаться тем же кодом, который его пишет — иначе правило
                    // «≥3 ночей → сгорание» мёртво. Пишем В ОБЕИХ ветках.
                    val currentStab = newQuestStats["stability"] ?: 15
                    val currentBurnout = newQuestStats["burnout"] ?: 0
                    val noSleepNights = newQuestStats["no_sleep_nights"] ?: 0

                    if (noSleepNights >= 3) {
                        // Принудительное сгорание
                        newQuestStats["burnout"] = BURNOUT_LETHAL
                        newQuestStats["energy"] = 0
                        newQuestStats["can_do_evening"] = 0
                        noSleepMessage = "Ночей без сна: $noSleepNights (≥3). Выгорание критическое ($BURNOUT_LETHAL🔥)."
                    } else {
                        if (currentStab >= qa.threshold) {
                            // УСПЕХ
                            newQuestStats["energy"] = 30
                            newQuestStats["burnout"] = currentBurnout + BURNOUT_PER_NIGHT
                            newQuestStats["can_do_evening"] = 1
                            newQuestStats["sleep_failed"] = 0
                            noSleepMessage = "Ролл успешен ($currentStab ≥ ${qa.threshold}). Не спал (+$BURNOUT_PER_NIGHT🔥)."
                        } else {
                            // ПРОВАЛ
                            newQuestStats["energy"] = 60
                            newQuestStats["burnout"] = currentBurnout
                            newQuestStats["can_do_evening"] = 0
                            newQuestStats["sleep_failed"] = 1
                            noSleepMessage = "Ролл провален ($currentStab < ${qa.threshold}). Уснул на 4 часа (+0🔥)."
                        }
                        newQuestStats["no_sleep_nights"] = noSleepNights + 1
                    }
                }
                ActionType.ADVANCE_DAY -> {
                    // ACTIVITY Фаза 2: день — данные, а не соглашение об именах.
                    // `toDay` есть — берём его (явный переход), иначе +1.
                    // День живёт в questStats["current_day"], чтобы не менять
                    // формат сейва: старые сейвы читаются без миграции.
                    val current = newQuestStats[DAY_KEY] ?: 0
                    val target = qa.toDay?.coerceAtLeast(1) ?: ((current + 1).coerceAtLeast(1))
                    // Только вперёд: назад день не откатывается — иначе
                    // повторное применение действий в реплее отмотало бы день.
                    if (target > current) {
                        newQuestStats[DAY_KEY] = target
                    }
                }
                ActionType.ROLL_RANDOM -> {
                    // ACTIVITY Фаза 5: seeded-ролл в questStats.
                    //
                    // Seed — хеш от (activityId, текущий шаг, rollId), а не
                    // последовательный вызов Random: при последовательном
                    // порядке результат зависел бы от того, сколько других
                    // действий стоит выше в списке, и реплей разошёлся бы
                    // с реальностью.
                    val statKey = qa.statId ?: continue
                    val rollId = qa.rollId ?: statKey
                    val lo = qa.rollMin
                    val hi = qa.rollMax
                    if (hi < lo) continue
                    val span = hi - lo + 1
                    val key = "$activityId|${s.active[activityId]?.currentStepId}|$rollId"
                    val hashed = key.hashCode().toLong()
                    val value = lo + (((hashed * 2654435761L) ushr 1) % span).toInt()
                    newQuestStats[statKey] = value
                }
                else -> {}
            }
        }

        // Применяем накопленные questStats один раз
        val updated = s.active[activityId]?.let {
            it.copy(questStats = newQuestStats.toMap(), lastMessage = noSleepMessage)
        } ?: return s
        // ACTIVITY Фаза 5 (TD-237): граница дня — точка пересчёта стадии.
        // Делаем это ЗДЕСЬ, а не в отдельном проходе: иначе стадия
        // двигалась бы при любом событии, а не только при смене дня,
        // и квест стал бы STALE посреди того же дня.
        val activity = registry.get(activityId)
        val staged = stageAfterDayAdvance(activity, updated, currentTick)
        // ACTIVITY Фаза 5: сброс недельных статов — та же граница дня.
        return s.withActive(applyWeeklyReset(activity, staged, currentTick))
    }

    /**
     * ACTIVITY Фаза 5: сбросить недельные статы в 0.
     *
     * Срабатывает только когда день реально сменился на начало новой недели
     * (каждый 7-й день). Иначе `weeklyReset` стирал бы накопленное на каждом
     * шаге, и менеджмент-квест был бы непроходим.
     *
     * Системные статы (`current_day`, `night_simulated_day`) сбрасывать
     * нельзя: обнуление `current_day` откатило бы календарь квеста назад,
     * и `ADVANCE_DAY` начал бы считать день заново.
     */
    /**
     * ACTIVITY Фаза 5: применить `Step.tickStats` при входе в шаг.
     *
     * Только при **первом** входе: `visitCount` читается ДО инкремента
     * этого входа, поэтому 0 означает «здесь ещё не были». Без этой
     * проверки точка возврата стала бы фармом ресурса — игрок ходит
     * туда-обратно и бесконечно восстанавливает кислород.
     *
     * Результат клампится в 0 снизу: отрицательный кислород или
     * боеприпасы — это не «долг», а ошибка модели.
     */
    private fun entered(active: ActiveActivity, step: Step?): ActiveActivity {
        if (step == null || step.tickStats.isEmpty()) return active
        if (active.visitCount(step.id) > 0) return active

        val stats = active.questStats.toMutableMap()
        for (tick in step.tickStats) {
            // Системные статы не трогаем: сдвиг `current_day` из шага
            // сломал бы календарь квеста и стадию.
            if (tick.stat in SYSTEM_QUEST_STATS) continue
            if (isReservedQuestStatKey(tick.stat)) continue
            val current = stats[tick.stat] ?: 0
            stats[tick.stat] = (current + tick.amount).coerceAtLeast(0)
        }
        return active.copy(questStats = stats)
    }

    private fun applyWeeklyReset(
        activity: Activity?,
        active: ActiveActivity,
        currentTick: Long,
    ): ActiveActivity {
        val keys = activity?.weeklyReset ?: return active
        if (keys.isEmpty()) return active

        val day = active.questStats[DAY_KEY] ?: return active
        // Сброс на границе недели: дни 7, 14, 21... День 1 — старт, не сброс.
        if (day <= 1 || day % DAYS_PER_WEEK != 0) return active

        val cleared = active.questStats.toMutableMap()
        var changed = false
        for (key in keys) {
            if (key in SYSTEM_QUEST_STATS) continue
            if (isReservedQuestStatKey(key)) continue
            if (cleared[key] != 0) {
                cleared[key] = 0
                changed = true
            }
        }
        if (!changed) return active
        return active.copy(questStats = cleared)
    }

    /**
     * ACTIVITY Фаза 5 (TD-237): пересчитать стадию по новому дню.
     *
     * Стадия считается от момента старта (`startedAtTick` → день 0).
     * `stageChangedAtTick` обновляется только при реальной смене, чтобы UI
     * мог отличить «только что стало STALE» от «висит в STALE третий день».
     *
     * Идемпотентно: повторный вызов на том же дне даёт ту же стадию и
     * не трогает тик смены. Это важно для реплея — `ADVANCE_DAY` может
     * примениться дважды при восстановлении состояния.
     */
    private fun stageAfterDayAdvance(
        activity: Activity?,
        active: ActiveActivity,
        currentTick: Long = 0L,
    ): ActiveActivity {
        val rules = activity?.stageRules ?: return active
        if (!rules.isEnabled) return active

        // День 0 — день старта. `current_day` считает с 1 для UI,
        // поэтому вычитаем единицу; отрицательное значение клампим.
        val elapsed = ((active.questStats[DAY_KEY] ?: 1) - 1).coerceAtLeast(0)
        val next = rules.stageAt(elapsed)
        if (next == active.stage) return active

        return active.copy(stage = next, stageChangedAtTick = currentTick)
    }

    /**
     * TD-128: смертельный предел при Выгорании > 120.
     * Сон может снизить burnout (до -15), но если после всех действий
     * он превысил 120 — игрок сгорает и попадает на финал.
     */
    private fun checkBurnoutDeath(
        state: ActivityState,
        activityId: String,
        activity: Activity,
    ): ActivityState {
        val active = state.active[activityId] ?: return state
        val burnout = active.questStats["burnout"] ?: 0
        val currentStep = activity.stepById(active.currentStepId)

        // TD-133: НЕ перебрасываем на финальный шаг.
        // Финальный шаг d5_trigger — CHOICE-шаг с кнопками «Сдать / Не сдавать / Уйти».
        // Телепорт туда при выгорании давал бы игроку возможность «Сдать» и получить
        // награду с BURNED_OUT на экране. Само выгорание разрешается в FinaleResolver
        // (burnout > 100 → BURNED_OUT), а Main.kt уже принудительно показывает результат.
        if (burnout > 100 && currentStep?.phase != StepPhase.FINALE) {
            return state.withActive(active.copy(readyToTurnIn = false))
        }
        return state
    }

    /**
     * TD-124: симуляция ночи ботов.
     * Каждый бот делает одно «действие» за ночь:
     *   - +8 к случайному стату (средний ролл d20)
     *   - -4 к другому случайному стату (усталость)
     */
    /**
     * Детерминированный d20 от `(activityId, stepId, salt)`.
     *
     * Заменяет `Random.nextInt(1, 21)` в механиках: при воспроизведении
     * реплея бросок обязан дать то же значение, иначе режим квеста
     * или результат проверки стата расходятся с записью.
     */
    private fun seededRoll1to20(activityId: String, stepId: String?, salt: String): Int {
        var h = activityId.hashCode()
        h = h * 31 + (stepId?.hashCode() ?: 0)
        h = h * 31 + salt.hashCode()
        // Приводим к 1..20 без отрицательных значений.
        val normalized = ((h.toLong() * 2654435761L) ushr 1).toInt()
        return (normalized.mod(20)) + 1
    }

    private fun simulateBotNight(
        botStats: Map<String, Map<String, Int>>,
        day: Int
    ): Map<String, Map<String, Int>> {
        val parameters = listOf("stability", "speed", "compat")
        val rng = kotlin.random.Random.Default

        return botStats.mapValues { (botId, stats) ->
            val bot = stats.toMutableMap()
            // Выбираем случайный стат для прокачки
            val statToGrow = parameters.random(rng)
            val currentVal = bot[statToGrow] ?: 15
            bot[statToGrow] = currentVal + 8

            // И немного ослабляем другой стат (усталость)
            val otherStats = parameters.filter { it != statToGrow }
            val statToLose = otherStats.random(rng)
            val loseVal = bot[statToLose] ?: 15
            bot[statToLose] = (loseVal - 4).coerceAtLeast(0)

            bot.toMap()
        }
    }

    /**
     * TD-124: симуляция действий ботов при переходе на утро нового дня.
     * TD-192: болтливость поднята с 3% до 5%:
     *  - 5% — бот пишет другому боту (раньше 3%);
     *  - 5% — бот делает полезное/вредное действие (раньше 3%);
     *  - 90% — молчит (было 94%).
     * Возвращает обновлённые questStats и список строк лога.
     *
     * TD-131: в живом логе боты подписаны именами (k0s/mur1/gr1m), а не
     * внутренними ID bot_1/2/3 — иначе игрок видит безымянных ботов и не
     * связывает их с командой на финальной сборке.
     */
    private fun simulateBotActions(
        currentQuestStats: Map<String, Int>,
        day: Int,
        currentLog: List<ChatMessage>
    ): Pair<Map<String, Int>, List<ChatMessage>> {
        val newStats = currentQuestStats.toMutableMap()
        val messages = mutableListOf<ChatMessage>()
        val rng = kotlin.random.Random.Default

        // TD-202: болтовня больше не 10% на бота — она переехала в отдельный
        // пул «ни о чём» (chatBotBanter), который вызывается при смене дня.
        // Здесь оставлены только ОСМЫСЛЕННЫЕ действия: спор с другим ботом
        // и полезное/вредное действие со статами.
        val chatterThreshold = 12
        val actionThreshold = 25
        val botIds = listOf("bot_1", "bot_2", "bot_3")

        botIds.forEach { botId ->
            val roll = rng.nextInt(100) // 0..99

            if (roll < chatterThreshold) {
                // 12% шанс: бот пишет другому боту (спор/подкол).
                val otherId = botIds.filter { it != botId }.random(rng)
                val dumbPhrases = listOf(
                    "ты опять забыл точку с запятой?",
                    "я видел твой коммит. Это было ужасно.",
                    "у тебя тесты падают. Я не буду это фиксить.",
                    "твой рефакторинг сломал мою ветку. Спасибо.",
                    "кто-нибудь объяснит, зачем ты это сделал?",
                    "я не сплю. Но и не работаю. Как ты.",
                )
                messages += Chat.bot(
                    day = day,
                    botId = botId,
                    text = dumbPhrases.random(rng),
                    target = otherId,
                )

            } else if (roll < actionThreshold) {
                // 5% шанс: бот делает полезное/вредное действие и пишет об этом
                val isHelp = rng.nextBoolean()
                val statToChange = listOf("stability", "speed", "compat").random(rng)

                val text = if (isHelp) {
                    newStats[statToChange] = (newStats[statToChange] ?: 15) + 5
                    "я пушнул фикс в '$statToChange'. Вроде собралось."
                } else {
                    newStats[statToChange] = ((newStats[statToChange] ?: 15) - 5).coerceAtLeast(0)
                    "кто-то ковырял '$statToChange' ночью. Я сделал бэкап."
                }
                messages += Chat.bot(
                    day = day,
                    botId = botId,
                    text = text,
                    target = Chat.SENDER_PLAYER,
                )
            }
            // В остальных 90% случаев бот просто молчит
        }

        return newStats to messages
    }

    /**
     * TD-202: болтовня ботов «ни о чём» — вызывается при смене дня.
     *
     * Отделено от [simulateBotActions], чтобы не смешивать
     * «действие со статами» и «треп в чате».
     * Возвращает 0–2 сообщения: иногда тишина, иногда двое перекинутся.
     */
    private fun chatBotBanter(day: Int): List<ChatMessage> {
        val rng = kotlin.random.Random.Default
        val botIds = listOf("bot_1", "bot_2", "bot_3")

        // 60% — полная тишина (чтобы не забивать лог).
        if (rng.nextInt(100) >= 40) return emptyList()

        val speaker = botIds.random(rng)
        val out = mutableListOf<ChatMessage>()

        // "Смешные картинки" — отдельный тип: текст в квадратных скобках,
        // UI рендерит его как стикер (без кавычек и печати).
        val stickers = listOf(
            "[стикер: кот в терминале]",
            "[стикер: утка смотрит на компилятор]",
            "[стикер: робопёс показывает большой палец]",
            "[стикер: тост с джемом в форме бага]",
            "[стикер: человек засыпает на клавиатуре]",
        )
        val banter = listOf(
            "кто-нибудь знает, почему у меня 42 варнинга?",
            "я сделал кофе. Он был холодный. Как и мой код.",
            "видел сегодня коммит в 4 утра. Не мой.",
            "почему в логе опять пишет кто-то без имени?",
            "я почти закончил. Осталось только всё переделать.",
            "мур1 опять спит. Мур1, ты здесь?",
        )

        val useSticker = rng.nextInt(100) < 35
        val text = if (useSticker) stickers.random(rng) else banter.random(rng)

        out += Chat.bot(
            day = day,
            botId = speaker,
            text = text,
            target = if (useSticker) null else botIds.filter { it != speaker }.random(rng),
        )

        // 30% — на болтовню кто-то отвечает (бот ↔ бот).
        if (rng.nextInt(100) < 30) {
            val responder = botIds.filter { it != speaker }.random(rng)
            out += Chat.bot(
                day = day,
                botId = responder,
                text = listOf(
                    "не я. И это официально.",
                    "я тоже это видел. Молчал.",
                    "записал. Потом посмотрю, что записал.",
                    "[стикер: робопёс делает вид, что не при делах]",
                ).random(rng),
                target = speaker,
            )
        }

        return out
    }

    /**
     * TD-124 / TD-200: генерация реакции ботов на действие игрока.
     *
     * Возвращает готовые [ChatMessage] — никаких строк "[bot_X] \"...\"".
     * Фильтр повторов работает по последнему сообщению в логе.
     */
    private fun generateBotReactionToAction(choiceId: String, day: Int): List<ChatMessage> {
        val rng = kotlin.random.Random.Default
        fun msg(botId: String, text: String) = Chat.bot(
            day = day,
            botId = botId,
            text = text,
            target = Chat.SENDER_PLAYER,
        )

        return when {
            choiceId.contains("collect_speed") -> listOf(
                msg("bot_1", "опять гонишься за скоростью? Не забудь про кэш.")
            )
            choiceId.contains("collect_stability") -> listOf(
                msg("bot_2", "стабильность — это хорошо. Меньше крашей.")
            )
            choiceId.contains("collect_compat") -> listOf(
                msg("bot_3", "совместимость? Главное, чтобы мой код не сломало.")
            )
            choiceId.contains("nosleep") -> listOf(
                msg("bot_1", "ты не спишь? Я тоже. Кофе уже не помогает.")
            )
            choiceId.contains("sleep_early") -> listOf(
                msg("bot_2", "спокойной ночи. Я ещё поковыряюсь.")
            )
            choiceId.contains("lie") -> listOf(
                msg("bot_3", "хм. Ты что-то скрываешь? Ладно, не моё дело.")
            )
            rng.nextInt(100) < 30 -> listOf( // 30% шанс на фоновое сообщение
                msg(
                    botId = "bot_${rng.nextInt(1, 4)}",
                    text = "у меня компилятор опять память жрёт. Кто-нибудь спит?",
                )
            )
            // TD-202: универсальный пул — чтобы боты реагировали
            // на ЛЮБОЕ действие, а не только на corelib-специфичные choiceId.
            else -> listOf(
                msg(
                    botId = "bot_${rng.nextInt(1, 4)}",
                    text = listOf(
                        "принял. Записал. Не спрашивай куда.",
                        "видел. Молчу. Но видел.",
                        "ок. Двигаемся дальше.",
                        "это было решение. Я не говорю, что хорошее.",
                        "[стикер: робопёс делает пометку в блокноте]",
                    ).random(rng),
                )
            )
        }
    }
}
