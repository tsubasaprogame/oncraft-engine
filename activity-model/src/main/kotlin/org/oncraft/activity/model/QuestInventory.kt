package org.oncraft.activity.model

import org.oncraft.primitive.PrimitiveDoc

/**
 * ACTIVITY Фаза 4a: инвентарь квеста поверх `questStats`.
 *
 * ## Почему не отдельное поле
 *
 * Инвентарь — обычная мапа `itemId -> count`. Если завести под неё
 * новое поле в `ActiveActivity`, любой старый сейв потребует миграции,
 * а `SaveMigrator` — новой версии формата. Хранение **внутри** уже
 * существующей `questStats: Map<String, Int>` даёт сериализацию
 * бесплатно: старые сейвы читаются как пустой инвентарь, новые — пишут
 * лишние ключи, которые старые версии просто проигнорируют.
 *
 * ## Ключи
 *
 * | Что | Ключ в `questStats` |
 * |---|---|
 * | предмет | `inventory.<itemId>` |
 * | применённая команда | `applied.<stepId>.<commandId>` |
 * | кэш запроса | `check.<stepId>.<queryKey>` |
 *
 * Префиксы нужны, чтобы инвентарь не столкнулся со статами квеста
 * (`stability`, `burnout`) и флагами (`can_do_evening`).
 *
 * ## Идемпотентность
 *
 * `applied.*` — маркер «эта команда на этом шаге уже применена». Без него
 * игрок, вернувшийся на тот же шаг, получал бы награду повторно.
 * Ключ включает `stepId`, поэтому одна и та же команда на **разных**
 * шагах применяется дважды — это допустимо и ожидаемо.
 */
object QuestInventory {

    /** Префикс ключа предмета в `questStats`. */
    const val ITEM_PREFIX = "inventory."

    /** Префикс маркера применённой команды. */
    const val APPLIED_PREFIX = "applied."

    /** Префикс кэша проверки. */
    const val CHECK_PREFIX = "check."

    /** Ключ предмета в `questStats`. */
    fun itemKey(itemId: String): String = ITEM_PREFIX + itemId

    /** Ключ маркера «команда применена». */
    fun appliedKey(stepId: String, commandId: String): String =
        APPLIED_PREFIX + stepId + "." + commandId

    /** Ключ кэша проверки. */
    fun checkKey(stepId: String, queryKey: String): String =
        CHECK_PREFIX + stepId + "." + queryKey

    /**
     * Сколько предметов в квесте.
     *
     * Отрицательные значения трактуются как 0: контент, записавший
     * `-5`, не должен давать «отрицательный инвентарь».
     */
    @PrimitiveDoc(
        kind = "condition",
        summary = "Проверить, сколько предметов нужного типа лежит в инвентаре квеста.",
        params = ["itemId: идентификатор предмета", "count: требуемое количество"],
    )
    fun count(questStats: Map<String, Int>, itemId: String): Int =
        (questStats[itemKey(itemId)] ?: 0).coerceAtLeast(0)

    /**
     * Все предметы квеста (непустые).
     *
     * Порядок — по `itemId`, а не по порядку `Map`: иначе UI-список
     * инвентаря зависел бы от истории вставок (та же ловушка, что
     * в LOD-дескрипторах).
     */
    @PrimitiveDoc(
        kind = "condition",
        summary = "Перечислить все непустые предметы инвентаря квеста.",
        params = [],
    )
    fun items(questStats: Map<String, Int>): List<Pair<String, Int>> =
        questStats
            .filterKeys { it.startsWith(ITEM_PREFIX) }
            .filterValues { it > 0 }
            .map { (key, count) -> key.removePrefix(ITEM_PREFIX) to count }
            .sortedBy { it.first }

    /**
     * Добавить предметы. Возвращает новую мапу (immutable-стиль).
     *
     * @param count сколько добавить; неположительное значение — без изменений
     */
    @PrimitiveDoc(
        kind = "action",
        summary = "Выдать игроку предметы в инвентарь квеста.",
        params = ["itemId: идентификатор предмета", "count: сколько выдать"],
    )
    fun grant(questStats: Map<String, Int>, itemId: String, count: Int): Map<String, Int> {
        if (count <= 0) return questStats
        val key = itemKey(itemId)
        val current = this.count(questStats, itemId)
        return questStats + (key to current + count)
    }

    /**
     * Забрать предметы.
     *
     * Если предметов меньше, чем просят, забирается **всё, что есть**,
     * и результат не уходит в минус. Выбор сделан в пользу этой модели,
     * а не отказа: команда квеста уже исполнена (шаг пройден), и
     * «отменить» её нельзя — можно только списать сколько получится.
     * Валидатор контента должен ловить такие расхождения заранее.
     *
     * @return пара (новая мапа, сколько **фактически** списано)
     */
    @PrimitiveDoc(
        kind = "action",
        summary = "Забрать предметы из инвентаря квеста, не уходя в минус.",
        params = ["itemId: идентификатор предмета", "count: сколько забрать"],
    )
    fun take(questStats: Map<String, Int>, itemId: String, count: Int): Pair<Map<String, Int>, Int> {
        if (count <= 0) return questStats to 0
        val current = this.count(questStats, itemId)
        val taken = minOf(current, count)
        if (taken == 0) return questStats to 0
        val remaining = current - taken
        val key = itemKey(itemId)
        val next = if (remaining == 0) questStats - key else questStats + (key to remaining)
        return next to taken
    }

    /** Применена ли команда на этом шаге. */
    fun isApplied(questStats: Map<String, Int>, stepId: String, commandId: String): Boolean =
        (questStats[appliedKey(stepId, commandId)] ?: 0) > 0

    /** Пометить команду как применённую. */
    fun markApplied(questStats: Map<String, Int>, stepId: String, commandId: String): Map<String, Int> =
        questStats + (appliedKey(stepId, commandId) to 1)
}
