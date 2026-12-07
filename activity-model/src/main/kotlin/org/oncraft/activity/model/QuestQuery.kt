package org.oncraft.activity.model

/**
 * ACTIVITY Фаза 4a: **проверка** состояния мира из квеста.
 *
 * ## Контракт: только чтение
 *
 * Запрос **не мутирует** ни `PlayerEngine`, ни `ShipInstance`. Это
 * отличие от [QuestCommand], и оно принципиальное: проверка вызывается
 * на входе в шаг и может вызываться в UI-рендере, поэтому не имеет права
 * менять состояние.
 *
 * Проверка `SHIP` при отсутствии корабля возвращает `0` — не исключение.
 * Квест, требующий предмет из трюма, просто не пройдёт, пока игрок не
 * сядет в корабль.
 *
 * ## Кэш
 *
 * Результат кэшируется в `questStats` по ключу
 * `check.<stepId>.<queryKey>`, чтобы не пересчитывать на каждом кадре.
 * Ключ включает `stepId` — при переходе на новый шаг кэш «сбрасывается»
 * естественным образом (новый ключ).
 *
 * @param source обязательный источник для [CheckItem]; для остальных
 *   типов игнорируется и остаётся `QUEST` по умолчанию
 */
data class QuestQuery(
    val type: QueryType,
    /** `CheckItem`: какой предмет проверяем. */
    val itemId: String? = null,
    /** `CheckItem`: какой источник опрашивать. */
    val source: ItemSource = ItemSource.QUEST,
    /** `CheckShipStat`: какой стат корабля (`maxHullHp`, `shieldReduction`, ...). */
    val statId: String? = null,
    /** `CheckPlayerResource`: ресурс игрока (`credits`, ...). */
    val resourceId: String? = null,
) {
    init {
        when (type) {
            QueryType.CHECK_ITEM ->
                require(!itemId.isNullOrBlank()) { "CheckItem требует itemId" }
            QueryType.CHECK_SHIP_STAT ->
                require(!statId.isNullOrBlank()) { "CheckShipStat требует statId" }
            QueryType.CHECK_PLAYER_RESOURCE ->
                require(!resourceId.isNullOrBlank()) { "CheckPlayerResource требует resourceId" }
        }
    }

    /**
     * Стабильный ключ кэша.
     *
     * Не использует `toString()` data-класса: порядок полей там может
     * измениться при рефакторинге, и ключ кэша молча «съедет».
     */
    val cacheKey: String
        get() = when (type) {
            QueryType.CHECK_ITEM -> "item:${source.id}:$itemId"
            QueryType.CHECK_SHIP_STAT -> "shipStat:$statId"
            QueryType.CHECK_PLAYER_RESOURCE -> "resource:$resourceId"
        }
}

/** Тип проверки. */
enum class QueryType {
    /** Есть ли предмет в указанном источнике. */
    CHECK_ITEM,

    /** Значение стата корабля (0, если корабля нет). */
    CHECK_SHIP_STAT,

    /** Числовое значение ресурса игрока (кредиты и т.п.). */
    CHECK_PLAYER_RESOURCE,
}

/**
 * ACTIVITY Фаза 4a: **команда** квеста — меняет состояние квеста.
 *
 * Мутирует **только** инвентарь квеста ([ItemSource.QUEST]). Забрать
 * предмет у игрока или корабля квест не может: для этого есть
 * `PlayerDialogueActionApplier` с типизированными последствиями.
 *
 * ## Идемпотентность
 *
 * Каждая команда имеет [commandId] — стабильный идентификатор в рамках
 * шага. Повторное применение с тем же `(stepId, commandId)` — no-op.
 * Это защищает от двойной награды, если игрок вернулся на шаг через
 * CHOICE-петлю или сейв загружен посреди обработки.
 */
sealed interface QuestCommand {
    /** Идентификатор команды для идемпотентности. */
    val commandId: String

    /** Выдать предметы в инвентарь квеста. */
    data class GrantQuestItem(
        override val commandId: String,
        val itemId: String,
        val count: Int = 1,
    ) : QuestCommand {
        init {
            require(itemId.isNotBlank()) { "GrantQuestItem требует itemId" }
            require(count > 0) { "GrantQuestItem: count должен быть > 0, было $count" }
        }
    }

    /** Забрать предметы из инвентаря квеста. */
    data class TakeQuestItem(
        override val commandId: String,
        val itemId: String,
        val count: Int = 1,
    ) : QuestCommand {
        init {
            require(itemId.isNotBlank()) { "TakeQuestItem требует itemId" }
            require(count > 0) { "TakeQuestItem: count должен быть > 0, было $count" }
        }
    }
}
