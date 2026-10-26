package org.oncraft.activity.engine

import org.oncraft.activity.model.ItemSource
import org.oncraft.activity.model.QuestCommand
import org.oncraft.activity.model.QuestInventory
import org.oncraft.activity.model.QuestQuery
import org.oncraft.activity.model.QueryType

/**
 * ACTIVITY Фаза 4a: исполнение [QuestQuery] и [QuestCommand].
 *
 * ## Разделение на два канала
 *
 * - [evaluate] **только читает**. Возвращает число, не меняя ничего.
 * - [applyCommand] **меняет только инвентарь квеста**. Идемпотентен.
 *
 * Разделение не косметическое: проверка может вызываться в UI-рендере
 * (сколько предметов у квеста), и если бы она умела менять состояние,
 * один лишний кадр перерисовки испортил бы прогресс.
 *
 * ## Источники — через функции, а не через реестры
 *
 * Движок не знает про `PlayerEngine` и `ShipInstance` (иначе потянул бы
 * `:slices-player` и `:ship-model` в `:activity-model` — нарушение
 * LayerRulesTest). Внешние данные приходят параметрами-функциями,
 * ровно как `ItemChecker` в TD-21.
 *
 * Пока источник не подключён, функция возвращает `0` — не исключение:
 * квест, проверяющий кредиты до того, как слой игрока подключён,
 * просто не пройдёт шаг, но не уронит игру.
 */
object QuestPrimitives {

    /**
     * Кэш проверок в `questStats`.
     *
     * Ключ включает `stepId`: при переходе на новый шаг старые записи
     * становятся недостижимыми и не мешают. Отдельной инвалидации не нужно.
     */
    fun cached(
        questStats: Map<String, Int>,
        stepId: String,
        query: QuestQuery,
    ): Int? = questStats[QuestInventory.checkKey(stepId, query.cacheKey)]

    /**
     * Вычислить значение запроса **без кэша**.
     *
     * @param questStats текущий инвентарь квеста (для [ItemSource.QUEST])
     * @param playerItems read-only доступ к инвентарю игрока
     * @param playerResource read-only доступ к ресурсу игрока
     * @param shipStat read-only доступ к статy корабля
     */
    fun evaluate(
        query: QuestQuery,
        questStats: Map<String, Int>,
        playerItems: (String) -> Int = { 0 },
        playerResource: (String) -> Int = { 0 },
        shipStat: (String) -> Int = { 0 },
    ): Int = when (query.type) {
        QueryType.CHECK_ITEM -> when (query.source) {
            ItemSource.QUEST -> QuestInventory.count(questStats, query.itemId!!)
            ItemSource.PLAYER -> playerItems(query.itemId!!)
            ItemSource.SHIP -> 0 // источники корабля подключаются на этапе UI/слотов
        }
        QueryType.CHECK_SHIP_STAT -> shipStat(query.statId!!)
        QueryType.CHECK_PLAYER_RESOURCE -> playerResource(query.resourceId!!)
    }

    /**
     * Вычислить с использованием кэша.
     *
     * @return пара (значение, обновлённые `questStats`) — кэш пишется
     *   только при первом обращении на этом шаге
     */
    fun evaluateCached(
        query: QuestQuery,
        stepId: String,
        questStats: Map<String, Int>,
        playerItems: (String) -> Int = { 0 },
        playerResource: (String) -> Int = { 0 },
        shipStat: (String) -> Int = { 0 },
    ): Pair<Int, Map<String, Int>> {
        cached(questStats, stepId, query)?.let { return it to questStats }
        val value = evaluate(query, questStats, playerItems, playerResource, shipStat)
        val key = QuestInventory.checkKey(stepId, query.cacheKey)
        return value to (questStats + (key to value))
    }

    /**
     * Применить команду квеста. Идемпотентно по `(stepId, commandId)`.
     *
     * @return пара (новые `questStats`, была ли команда фактически применена).
     *   `false` означает «уже применялась» — повторной награды не будет.
     */
    fun applyCommand(
        command: QuestCommand,
        stepId: String,
        questStats: Map<String, Int>,
    ): Pair<Map<String, Int>, Boolean> {
        if (QuestInventory.isApplied(questStats, stepId, command.commandId)) {
            return questStats to false
        }
        val updated = when (command) {
            is QuestCommand.GrantQuestItem ->
                QuestInventory.grant(questStats, command.itemId, command.count)
            is QuestCommand.TakeQuestItem ->
                QuestInventory.take(questStats, command.itemId, command.count).first
        }
        return QuestInventory.markApplied(updated, stepId, command.commandId) to true
    }
}
