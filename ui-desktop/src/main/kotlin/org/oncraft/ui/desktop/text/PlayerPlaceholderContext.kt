package org.oncraft.ui.desktop.text

import org.oncraft.activity.model.PlaceholderContext

/**
 * ACTIVITY Фаза 6: контекст подстановки из состояния игрока и квеста.
 *
 * ## Почему реализация в UI, а не в `:activity-model`
 *
 * Интерфейс [PlaceholderContext] живёт в модели — чтобы резолвер не зависел
 * от `:player-model`. Реализация же нужна там, где оба мира видны.
 * Здесь достаточно простых значений: экран уже получил их параметрами.
 *
 * ## Почему `npcName` и `factionName` возвращают `null`
 *
 * Реестров NPC и фракций у экрана нет — их пришлось бы протаскивать через
 * всю цепочку вызовов ради редкого плейсхолдера. `null` даёт честный
 * `UNKNOWN`-фрагмент: игрок увидит `{name:npc:x}`, а валидатор уже
 * предупредит разработчика. Это лучше, чем молчаливая пустая строка.
 *
 * @param credits деньги игрока
 * @param reputation репутация по фракциям
 * @param flags установленные флаги
 * @param questStats статы текущего квеста
 * @param day текущий день квеста
 */
class PlayerPlaceholderContext(
    private val credits: Long,
    private val reputation: Map<String, Int>,
    private val flags: Set<String>,
    private val questStats: Map<String, Int>,
    private val day: Int,
) : PlaceholderContext {

    override fun credits(): Long = credits

    /**
     * Репутация с фракцией.
     *
     * Отсутствующая фракция даёт `null`, а не `0`: «репутации нет»
     * и «репутация нулевая» — разные вещи, и первая должна ловиться
     * валидатором, а не показываться как увертельный ноль.
     */
    override fun reputation(factionId: String): Int? = reputation[factionId]

    /** Флаг: множество известно, значит отсутствие — это «нет». */
    override fun flag(flag: String): Boolean = flag in flags

    /**
     * Предметы квеста.
     *
     * Инвентарь квеста живёт в `questStats` под префиксом `inv:<id>`
     * (см. `QuestInventory`). Отдельного доступа у экрана нет.
     */
    override fun item(itemId: String): Int? = questStats["inv:$itemId"] ?: 0

    override fun stat(statId: String): Int? = questStats[statId]

    override fun day(): Int = day

    /** Имён NPC у экрана нет — см. комментарий класса. */
    override fun npcName(npcId: String): String? = null

    /** Имён фракций у экрана нет — см. комментарий класса. */
    override fun factionName(factionId: String): String? = null
}
