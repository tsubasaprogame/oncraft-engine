package org.oncraft.activity.model

sealed interface MergeOutcome {
    /** Состояние слито без потерь. */
    data class Merged(val state: ActiveActivity) : MergeOutcome

    /**
     * Состояние слито, но часть данных разрешилась в пользу одной стороны.
     *
     * Не ошибка: правила коопа получают список полей и решают, важно ли это.
     */
    data class MergedWithLoss(
        val state: ActiveActivity,
        val lostFields: List<String>,
    ) : MergeOutcome

    /**
     * Слияние невозможно без решения правил: расходится шаг или активность.
     */
    data class Conflict(
        val reason: String,
        val current: ActiveActivity,
        val incoming: ActiveActivity,
    ) : MergeOutcome
}
