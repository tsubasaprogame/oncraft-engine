package org.oncraft.activity.model

/**
 * ACTIVITY Фаза 6: то, что нужно тексту для подстановки значений.
 *
 * ## Почему провайдер, а не прямой доступ к `PlayerState`
 *
 * `:activity-model` не зависит от `:player-model` (иначе сломался бы
 * `LayerRulesTest`). Но тексту нужны кредиты, репутация и флаги —
 * они живут в `PlayerState`.
 *
 * Поэтому модуль объявляет **интерфейс**, а реализацию подставляет слой,
 * которому оба мира доступны (`:slices-session`). Тот же приём, что
 * с `locationProvider` в движке: данные снаружи, логика внутри.
 *
 * ## Почему все методы возвращают `null` при отсутствии данных
 *
 * `null` означает «такого источника нет» и даёт `UNKNOWN`-фрагмент.
 * Это честнее, чем `0`: «репутация 0» и «репутации с такой фракцией
 * не существует» — разные вещи, и вторая должна ловиться валидатором.
 */
interface PlaceholderContext {

    /** Деньги игрока. */
    fun credits(): Long?

    /** Репутация с фракцией; `null` — фракции нет в состоянии. */
    fun reputation(factionId: String): Int?

    /** Флаг установлен? `null` — понятие флагов недоступно. */
    fun flag(flag: String): Boolean?

    /** Сколько предметов в инвентаре квеста; `null` — инвентарь недоступен. */
    fun item(itemId: String): Int?

    /** Числовой стат квеста; `null` — стата нет. */
    fun stat(statId: String): Int?

    /** Текущий день квеста; `null` — день неизвестен. */
    fun day(): Int?

    /** Отображаемое имя NPC; `null` — NPC не найден. */
    fun npcName(npcId: String): String?

    /** Отображаемое имя фракции; `null` — фракция не найдена. */
    fun factionName(factionId: String): String?

    companion object {
        /**
         * Контекст без данных: всё `null`, любой плейсхолдер станет
         * `UNKNOWN`. Нужен для тестов и для случаев, когда UI рисует
         * текст без доступа к состоянию.
         */
        val EMPTY: PlaceholderContext = object : PlaceholderContext {
            override fun credits(): Long? = null
            override fun reputation(factionId: String): Int? = null
            override fun flag(flag: String): Boolean? = null
            override fun item(itemId: String): Int? = null
            override fun stat(statId: String): Int? = null
            override fun day(): Int? = null
            override fun npcName(npcId: String): String? = null
            override fun factionName(factionId: String): String? = null
        }
    }
}
