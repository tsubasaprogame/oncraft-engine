package org.oncraft.activity.model

/**
 * Слияние двух версий одного состояния активности.
 *
 * ## Зачем это нужно
 *
 * `GroupActivity.withStateOf` заменяет доску игрока целиком. В соло это
 * безопасно: писать может только сам игрок. В коопе доска приходит из сети,
 * и две стороны могут прислать свои версии одного шага — например, игрок
 * нажал выбор, а в это же время ему пришло событие от хоста.
 *
 * Простая перезапись «побеждает последний» теряет одно из изменений молча:
 * либо выбор, либо ночную симуляцию, либо сообщение чата. Игрок видит, что
 * прогресс откатился, и это невозможно воспроизвести.
 *
 * ## Модель, а не разрешение конфликтов
 *
 * Здесь нет стратегии «кто прав» — она принадлежит правилам коопа. Здесь
 * только **слияние совместимого**: то, что можно объединить без потери,
 * объединяется; то, что противоречит, помечается и возвращается вызывающему
 * для решения.
 *
 * @see MergeOutcome
 */
object ActivityMerge {

    /**
     * Слить [incoming] поверх [current].
     *
     * @param authorityWhoseStep кто владеет `currentStepId` при расхождении.
     *   `null` означает, что расхождение шага недопустимо и должно быть
     *   возвращено как [MergeOutcome.Conflict].
     */
    fun merge(
        current: ActiveActivity,
        incoming: ActiveActivity,
        authorityWhoseStep: String? = null,
    ): MergeOutcome {
        if (current.activityId != incoming.activityId) {
            return MergeOutcome.Conflict(
                reason = "Разные активности: ${current.activityId} и ${incoming.activityId}",
                current = current,
                incoming = incoming,
            )
        }

        val step = when {
            current.currentStepId == incoming.currentStepId -> current.currentStepId
            authorityWhoseStep == null -> return MergeOutcome.Conflict(
                reason = "Шаг расходится: ${current.currentStepId} и ${incoming.currentStepId}",
                current = current,
                incoming = incoming,
            )
            // Выигрывает указанная сторона.
            authorityWhoseStep == AUTHORITY_INCOMING -> incoming.currentStepId
            else -> current.currentStepId
        }

        // Прогресс имеет смысл только внутри шага: при смене шага он
        // начинается заново, и складывать его нельзя.
        val sameStep = current.currentStepId == incoming.currentStepId
        val progress = if (sameStep) maxOf(current.progress, incoming.progress) else {
            if (step == current.currentStepId) current.progress else incoming.progress
        }

        val merged = current.copy(
            currentStepId = step,
            progress = progress,
            // Флаги монтонны: слияние — объединение. Снятие флага отдельным
            // действием, а не следствием слияния.
            readyToTurnIn = current.readyToTurnIn || incoming.readyToTurnIn,
            tracked = current.tracked || incoming.tracked,
            // Счётчики берут максимум: обе стороны считали один и тот же факт.
            questStats = mergeMax(current.questStats, incoming.questStats),
            botStats = mergeNestedMax(current.botStats, incoming.botStats),
            noSleepNights = maxOf(current.noSleepNights, incoming.noSleepNights),
            canDoEvening = current.canDoEvening && incoming.canDoEvening,
            visitedCounts = mergeMax(current.visitedCounts, incoming.visitedCounts),
            usedSocialPhrases = current.usedSocialPhrases + incoming.usedSocialPhrases,
            // Строковые параметры не складываются: берём более поздний,
            // если он отличается.
            stringStats = if (incoming.stringStats.isEmpty()) {
                current.stringStats
            } else {
                current.stringStats + incoming.stringStats
            },
            questMode = incoming.questMode ?: current.questMode,
            // Чат — объединение без повторов: две стороны могли дописать
            // разные сообщения в один и тот же день.
            chatLog = mergeChat(current.chatLog, incoming.chatLog),
            // Стадия только растёт: откат стадии — решение правил, не слияния.
            stage = if (incoming.stage.ordinal >= current.stage.ordinal) incoming.stage else current.stage,
            lastMessage = incoming.lastMessage ?: current.lastMessage,
            // Момент старта шага берём более ранний: шаг начался тогда,
            // когда его начали впервые.
            currentStepStartedAtTick = earlierTick(
                current.currentStepStartedAtTick,
                incoming.currentStepStartedAtTick,
            ),
        )

        val lostFields = detectLost(current, incoming, merged)
        return if (lostFields.isEmpty()) {
            MergeOutcome.Merged(merged)
        } else {
            MergeOutcome.MergedWithLoss(merged, lostFields)
        }
    }

    const val AUTHORITY_CURRENT = "current"
    const val AUTHORITY_INCOMING = "incoming"

    /**
     * Поля, где обе стороны имели значения и одно из них не выжило.
     *
     * Пустой `questMode` у одной стороны и заполненный у другой — это не
     * потеря: одна сторона просто ещё не знала. Потерей считается только
     * расхождение непустых значений.
     */
    private fun detectLost(
        current: ActiveActivity,
        incoming: ActiveActivity,
        merged: ActiveActivity,
    ): List<String> {
        val lost = mutableListOf<String>()
        if (current.questMode != null && incoming.questMode != null &&
            current.questMode != incoming.questMode
        ) {
            lost += "questMode"
        }
        if (merged.stage.ordinal < current.stage.ordinal ||
            merged.stage.ordinal < incoming.stage.ordinal
        ) {
            lost += "stage"
        }
        if (!merged.canDoEvening && (current.canDoEvening || incoming.canDoEvening)) {
            // canDoEvening ложно у одной из сторон — это ограничение,
            // а не потеря. Но фиксируем: правила должны это увидеть.
            lost += "canDoEvening"
        }
        return lost
    }

    private fun mergeMax(a: Map<String, Int>, b: Map<String, Int>): Map<String, Int> {
        if (b.isEmpty()) return a
        if (a.isEmpty()) return b
        val out = LinkedHashMap<String, Int>(a.size + b.size)
        out.putAll(a)
        for ((key, value) in b) {
            val existing = out[key]
            out[key] = if (existing == null) value else maxOf(existing, value)
        }
        return out
    }

    private fun mergeNestedMax(
        a: Map<String, Map<String, Int>>,
        b: Map<String, Map<String, Int>>,
    ): Map<String, Map<String, Int>> {
        if (b.isEmpty()) return a
        if (a.isEmpty()) return b
        val out = LinkedHashMap<String, Map<String, Int>>(a.size + b.size)
        out.putAll(a)
        for ((key, value) in b) {
            val existing = out[key]
            out[key] = if (existing == null) value else mergeMax(existing, value)
        }
        return out
    }

    private fun mergeChat(a: List<ChatMessage>, b: List<ChatMessage>): List<ChatMessage> {
        if (b.isEmpty()) return a
        if (a.isEmpty()) return b
        val seen = LinkedHashSet<ChatMessage>(a.size + b.size)
        seen.addAll(a)
        seen.addAll(b)
        // Порядок сохраняется по появлению: сначала история текущей стороны,
        // затем недостающие сообщения входящей.
        return seen.toList()
    }

    private fun earlierTick(a: Long?, b: Long?): Long? = when {
        a == null -> b
        b == null -> a
        else -> minOf(a, b)
    }
}

