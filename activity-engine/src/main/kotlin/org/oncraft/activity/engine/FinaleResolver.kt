package org.oncraft.activity.engine

import org.oncraft.activity.model.ActiveActivity
import org.oncraft.activity.model.FinaleResult
import org.oncraft.activity.model.FinaleType
import org.oncraft.stat.model.StatConfig

/**
 * Разрешение финала квеста.
 *
 * Принимает ActiveActivity (questStats, botStats, flags) и StatConfig,
 * вычисляет Σ активных параметров игрока + 3 ботов и определяет тип финала.
 *
 * Приоритет финалов (от высшего к низшему):
 *   1. BURNED_OUT    — burnout > 100
 *   2. OWN           — burnout 90..100 + clean (no lies/steals)
 *   3. TOGETHER      — teamSum >= threshold + clean
 *   4. CRACKED       — teamSum >= threshold + lied or stolen
 *   5. ALMOST        — teamSum >= threshold - 50
 *   6. ITEM_FAIL     — min(param) < 25 (игрок ИЛИ хотя бы один бот)
 *   7. DEAD_ENGINE   — fallback
 *
 * MVP: burnout берётся из questStats["burnout"],
 * flags "caught_lying"/"caught_stealing" — из questStats keys.
 * В будущем: flags из PlayerState, burnout из отдельного счётчика.
 */
object FinaleResolver {

    private val BOT_IDS = listOf("bot_1", "bot_2", "bot_3")

    /**
     * Разрешить финал по состоянию квеста.
     *
     * @param active          ActiveActivity с questStats + botStats
     * @param statConfig      StatConfig для определения активных параметров
     * @param teamThreshold   порог для команды (из StatSchema.teamThresholds[4])
     *
     * @return FinaleResult — тип, заголовок, текст, isSuccess
     */
    fun resolve(
        active: ActiveActivity,
        statConfig: StatConfig,
        teamThreshold: Int
    ): FinaleResult {
        val burnout = active.questStats["burnout"] ?: 0
        val hasLied = active.questStats.containsKey("caught_lying")
        val hasStolen = active.questStats.containsKey("caught_stealing")
        val isClean = !hasLied && !hasStolen

        val activeParams = statConfig.schema.activeParameters()

        // Σ игрока
        val playerSum = activeParams.sumOf {
            active.questStats[it.id.raw] ?: it.start
        }

        // Σ ботов (fallback на start, если бот не получал действий)
        val botSum = BOT_IDS.sumOf { botId ->
            val stats = active.botStats[botId] ?: emptyMap()
            activeParams.sumOf { stats[it.id.raw] ?: it.start }
        }

        // Итоговый Σ команды (игрок + 3 бота)
        val teamSum = playerSum + botSum

        // Личный провал: хотя бы у одного бота ИЛИ у игрока параметр < 25
        val playerMinParam = activeParams.minOf {
            active.questStats[it.id.raw] ?: it.start
        }
        val anyBotFails = BOT_IDS.any { botId ->
            val stats = active.botStats[botId] ?: emptyMap()
            activeParams.any { (stats[it.id.raw] ?: it.start) < 25 }
        }

        // Приоритет: Сгорел > Свой > Вместе > Почти > С трещиной > Провал > Мёртвый
        return when {
            // 1. Сгорел — burnout критический
            burnout > 100 -> FinaleResult(
                type = FinaleType.BURNED_OUT,
                title = "Сгорел",
                text = "Ты не дождался дедлайна. Ты упал раньше. Монитор горит. Ты — нет.",
                isSuccess = false
            )

            // 2. Свой — выгорел, но чист
            burnout in 90..100 && isClean -> FinaleResult(
                type = FinaleType.OWN,
                title = "Свой",
                text = "Ты дошёл. Ты один. Ты выгорел. Ты не сдал. Ты — свой.",
                isSuccess = true
            )

            // 3. Вместе — teamSum >= threshold + clean
            teamSum >= teamThreshold && isClean -> FinaleResult(
                type = FinaleType.TOGETHER,
                title = "Вместе",
                text = "Ты сдал. Они сдали. Никто не соврал. Это редкость. Это не награда. Это просто факт.",
                isSuccess = true
            )

            // 4. С трещиной — teamSum >= threshold + lied/stolen
            teamSum >= teamThreshold -> FinaleResult(
                type = FinaleType.CRACKED,
                title = "С трещиной",
                text = "Ты сдал. Кто-то — не ты — врал. Все получили результат. Один — с трещиной.",
                isSuccess = true
            )

            // 5. Почти — близко к порогу
            teamSum >= teamThreshold - 50 -> FinaleResult(
                type = FinaleType.ALMOST,
                title = "Почти",
                text = "Ты почти. Не хватило одной ночи. Или одной правды. Или одного человека.",
                isSuccess = false
            )

            // 6. Провал по предмету — min(param) < 25 (игрок ИЛИ бот)
            playerMinParam < 25 || anyBotFails -> FinaleResult(
                type = FinaleType.ITEM_FAIL,
                title = "Провал по предмету",
                text = "Двое сдали. Один — нет. У одного параметр <25. Это не команда. Это двое и один.",
                isSuccess = false
            )

            // 7. Мёртвый движок — fallback
            else -> FinaleResult(
                type = FinaleType.DEAD_ENGINE,
                title = "Мёртвый движок",
                text = "Заказчик ушёл. Без письма. Без объяснений. Просто тишина. corelib остаётся мёртвым. Ветка закрыта.",
                isSuccess = false
            )
        }
    }

    /**
     * Восстановить FinaleResult по типу (для повторного входа).
     * Тексты дублируются из resolve() — единственный источник правды.
     */
    fun createResultByType(type: FinaleType): FinaleResult {
        return when (type) {
            FinaleType.BURNED_OUT -> FinaleResult(
                type = FinaleType.BURNED_OUT,
                title = "Сгорел",
                text = "Ты не дождался дедлайна. Ты упал раньше. Монитор горит. Ты — нет.",
                isSuccess = false
            )
            FinaleType.OWN -> FinaleResult(
                type = FinaleType.OWN,
                title = "Свой",
                text = "Ты дошёл. Ты один. Ты выгорел. Ты не сдал. Ты — свой.",
                isSuccess = true
            )
            FinaleType.TOGETHER -> FinaleResult(
                type = FinaleType.TOGETHER,
                title = "Вместе",
                text = "Ты сдал. Они сдали. Никто не соврал. Это редкость. Это не награда. Это просто факт.",
                isSuccess = true
            )
            FinaleType.CRACKED -> FinaleResult(
                type = FinaleType.CRACKED,
                title = "С трещиной",
                text = "Ты сдал. Кто-то — не ты — врал. Все получили результат. Один — с трещиной.",
                isSuccess = true
            )
            FinaleType.ALMOST -> FinaleResult(
                type = FinaleType.ALMOST,
                title = "Почти",
                text = "Ты почти. Не хватило одной ночи. Или одной правды. Или одного человека.",
                isSuccess = false
            )
            FinaleType.ITEM_FAIL -> FinaleResult(
                type = FinaleType.ITEM_FAIL,
                title = "Провал по предмету",
                text = "Двое сдали. Один — нет. У одного параметр <25. Это не команда. Это двое и один.",
                isSuccess = false
            )
            FinaleType.DEAD_ENGINE -> FinaleResult(
                type = FinaleType.DEAD_ENGINE,
                title = "Мёртвый движок",
                text = "Заказчик ушёл. Без письма. Без объяснений. Просто тишина. corelib остаётся мёртвым. Ветка закрыта.",
                isSuccess = false
            )
        }
    }
}
