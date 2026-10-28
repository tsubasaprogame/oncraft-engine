package org.oncraft.activity.engine

import org.oncraft.activity.model.ActiveActivity
import org.oncraft.activity.model.FinaleConditionContext
import org.oncraft.activity.model.FinaleOutcome
import org.oncraft.activity.model.FinaleResult
import org.oncraft.activity.model.FinaleRule
import org.oncraft.activity.model.FinaleType
import org.oncraft.activity.model.evaluateFinaleCondition
import org.oncraft.stat.model.StatConfig

/**
 * ACTIVITY Фаза 3: резолвер финалов по данным.
 *
 * ## Как работает
 *
 * Правила финалов приходят из `Activity.finaleRules` (JSON). Резолвер
 * сортирует их по `priority` **по убыванию** и возвращает первое правило,
 * чьё условие истинно. Никаких `if (burnout > 100)` в Kotlin.
 *
 * ## Обратная совместимость (важно)
 *
 * Если `finaleRules` пуст — вызывается старый [FinaleResolver.resolve].
 * Это гарантирует, что контент без секции `finaleRules` ведёт себя
 * **точно так же**, как до фазы 3, и четыре теста-стража corelib
 * остаются зелёными без правки ожиданий.
 *
 * ## Детерминизм
 *
 * `RandomChance` берёт ролл из [FinaleConditionContext.roll] — хеш от
 * `(questId, currentStepId, day, rollId, seed)`. Два прогона одного
 * сейва дают одинаковый финал (TD-230).
 */
object DataDrivenFinaleResolver {

    /**
     * Разрешить финал по правилам из контента, с откатом на старый резолвер.
     *
     * @param rules правила финалов из `Activity.finaleRules` (может быть пустым)
     * @param active состояние квеста
     * @param statConfig схема статов (для вычисления teamSum/threshold)
     * @param playerFlags флаги игрока
     * @param seed стабильный seed сессии
     * @param itemHeldProvider резолвер предметов (фаза 4a; null → `ItemHeld` = false)
     * @return результат финала
     */
    fun resolve(
        rules: List<FinaleRule>,
        active: ActiveActivity,
        statConfig: StatConfig,
        playerFlags: Set<String> = emptySet(),
        seed: Long = 0L,
        itemHeldProvider: ((String, String) -> Boolean)? = null,
        visitedStepsProvider: ((String) -> Boolean)? = null,
    ): FinaleResult {
        // Контент без секции finaleRules — старое поведение без изменений.
        if (rules.isEmpty()) {
            return FinaleResolver.resolve(
                active = active,
                statConfig = statConfig,
                teamThreshold = resolveTeamThreshold(active, statConfig),
                playerFlags = playerFlags,
            )
        }

        val ctx = buildContext(
            active = active,
            statConfig = statConfig,
            playerFlags = playerFlags,
            seed = seed,
            itemHeldProvider = itemHeldProvider,
            visitedStepsProvider = visitedStepsProvider,
        )

        // Приоритет по убыванию; при равенстве — по id, чтобы порядок
        // не зависел от порядка в JSON и порядок Map (детерминизм).
        val ordered = rules.sortedWith(
            compareByDescending<FinaleRule> { it.priority }.thenBy { it.id },
        )

        for (rule in ordered) {
            if (evaluateFinaleCondition(rule.condition, ctx)) {
                return toResult(rule, ctx)
            }
        }

        // Ни одно правило не сработало — безопасный дефолт.
        return FinaleResolver.createResultByType(FinaleType.DEAD_ENGINE)
    }

    /**
     * Вычислить контекст — вынесено отдельно для тестов.
     */
    fun buildContext(
        active: ActiveActivity,
        statConfig: StatConfig,
        playerFlags: Set<String> = emptySet(),
        seed: Long = 0L,
        itemHeldProvider: ((String, String) -> Boolean)? = null,
        visitedStepsProvider: ((String) -> Boolean)? = null,
        /**
         * ACTIVITY Фаза 4b: состояние группы или `null` в соло.
         *
         * В соло `teamSum` остаётся прежним (игрок + боты соцдействий).
         * В коопе туда добавляются напарники — иначе `TeamSumAtLeast`
         * считал бы команду по одному игроку.
         */
        group: org.oncraft.activity.model.GroupActivity? = null,
        /** Кто считается напарниками: все принятые игроки. */
        acceptedPlayerIds: Set<String> = emptySet(),
        /**
         * id текущего игрока. Нужен, чтобы **не посчитать себя дважды**:
         * мой прогресс уже в `playerSum`, а `group.boards` содержит
         * доску каждого, включая мою.
         */
        selfPlayerId: String? = null,
    ): FinaleConditionContext {
        val activeParams = statConfig.schema.activeParameters()
        val playerSum = activeParams.sumOf { active.questStats[it.id.raw] ?: it.start }
        val safeBotStats = active.botStats ?: emptyMap()
        val botSum = safeBotStats.values.sumOf { bot ->
            activeParams.sumOf { bot[it.id.raw] ?: it.start }
        }
        return FinaleConditionContext(
            questStats = active.questStats,
            playerFlags = playerFlags,
            teamSum = playerSum + botSum + coopSum(group, acceptedPlayerIds, active.activityId, statConfig, selfPlayerId),
            teamThreshold = resolveTeamThreshold(active, statConfig),
            currentStepId = active.currentStepId,
            questId = active.activityId,
            day = active.questStats["day"] ?: 0,
            seed = seed,
            itemHeldProvider = itemHeldProvider,
            visitedStepsProvider = visitedStepsProvider,
        )
    }

    /**
     * ACTIVITY Фаза 4b: вклад напарников в `teamSum`.
     *
     * ## Почему не суммируем всё подряд
     *
     * `group.boards` содержит доску **каждого** игрока, включая моего.
     * Мой прогресс уже посчитан как `playerSum` по `active.questStats`.
     * Если прибавить его ещё раз, сумма удвоится — и порог команды
     * сработает вдвое раньше, чем задумал автор.
     *
     * Поэтому мой id исключается, и остаются только напарники.
     *
     * ## Почему берём `shared`, если доски нет
     *
     * Игрок мог ещё не открыть квест — `stateOf` вернёт `shared`,
     * и он посчитается как базовый. Это лучше, чем пропустить
     * участника молча.
     */
    private fun coopSum(
        group: org.oncraft.activity.model.GroupActivity?,
        acceptedPlayerIds: Set<String>,
        activityId: String,
        statConfig: StatConfig,
        selfPlayerId: String?,
    ): Int {
        // Соло: группы нет — прибавки ноль, поведение прежнее.
        if (group == null || group.isSolo) return 0

        val params = statConfig.schema.activeParameters()
        val candidates = acceptedPlayerIds.ifEmpty { group.boards.keys }
        // Без id себя мы не знаем, кого исключать — безопаснее не считать
        // никого, чем посчитать себя дважды и сломать порог.
        val partners = if (selfPlayerId == null) emptySet() else candidates - selfPlayerId

        return partners.sumOf { partnerId ->
            val state = group.stateOf(partnerId)
            val active = state.findActive(activityId)
                ?: return@sumOf 0   // не открыл этот квест — не участвует
            params.sumOf { active.questStats[it.id.raw] ?: it.start }
        }
    }

    /**
     * Порог команды из `StatSchema.teamThresholds[4]`, с фолбэком.
     *
     * Число `4` — размер команды по умолчанию (игрок + 3 бота),
     * как в старом `FinaleResolver`.
     */
    private fun resolveTeamThreshold(active: ActiveActivity, statConfig: StatConfig): Int {
        val teamSize = 1 + (active.botStats?.size ?: 0)
        return statConfig.schema.teamThreshold(teamSize)
            ?: statConfig.schema.teamThreshold(4)
            ?: 0
    }

    private fun toResult(rule: FinaleRule, ctx: FinaleConditionContext): FinaleResult {
        val base = rule.finaleType?.let { FinaleResolver.createResultByType(it) }
        val outcome: FinaleOutcome = rule.outcome
        val details = "Команда: ${ctx.teamSum} / ${ctx.teamThreshold} | " +
            "Мин. параметр: ${ctx.questStats.values.minOrNull() ?: 0} | " +
            "Выгорание: ${ctx.stat("burnout")}"
        return if (base == null) {
            FinaleResult(
                type = FinaleType.DEAD_ENGINE,
                title = outcome.title,
                text = outcome.text,
                isSuccess = outcome.isSuccess,
                details = details,
            )
        } else {
            base.copy(
                title = outcome.title.ifBlank { base.title },
                text = outcome.text.ifBlank { base.text },
                isSuccess = outcome.isSuccess,
                details = details,
            )
        }
    }
}
