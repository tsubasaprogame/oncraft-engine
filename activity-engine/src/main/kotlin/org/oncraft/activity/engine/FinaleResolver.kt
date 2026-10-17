package org.oncraft.activity.engine

import org.oncraft.activity.model.ActiveActivity
import org.oncraft.activity.model.FinaleResult
import org.oncraft.activity.model.FinaleType
import org.oncraft.stat.model.StatConfig

/**
 * Разрешение финала квеста.
 *
 * Принимает ActiveActivity (questStats, flags) и StatConfig,
 * вычисляет Σ активных параметров и определяет тип финала.
 *
 * Приоритет финалов (от высшего к низшему):
 *   1. BURNED_OUT    — burnout > 100
 *   2. OWN           — burnout 90..100 + clean (no lies/steals)
 *   3. TOGETHER      — Σ >= threshold + clean
 *   4. CRACKED       — Σ >= threshold + lied or stolen
 *   5. ALMOST        — Σ >= threshold - 50
 *   6. ITEM_FAIL     — min(param) < 25
 *   7. DEAD_ENGINE   — fallback
 *
 * MVP: burnout берётся из questStats["burnout"],
 * flags "caught_lying"/"caught_stealing" — из questStats keys.
 * В будущем: flags из PlayerState, burnout из отдельного счётчика.
 */
object FinaleResolver {

    /**
     * Разрешить финал по состоянию квеста.
     *
     * @param active          ActiveActivity с questStats
     * @param statConfig      StatConfig для определения активных параметров
     * @param teamThreshold   порог для команды (из StatSchema.teamThresholds[1])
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

        // Считаем Σ активных параметров (fallback на start)
        val activeParams = statConfig.schema.activeParameters()
        val sum = activeParams.sumOf {
            active.questStats[it.id.raw] ?: it.start
        }

        // Минимальный параметр (для ITEM_FAIL)
        val minParam = activeParams.minOf {
            active.questStats[it.id.raw] ?: it.start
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

            // 3. Вместе — Σ >= threshold + clean
            sum >= teamThreshold && isClean -> FinaleResult(
                type = FinaleType.TOGETHER,
                title = "Вместе",
                text = "Ты сдал. Они сдали. Никто не соврал. Это редкость. Это не награда. Это просто факт.",
                isSuccess = true
            )

            // 4. С трещиной — Σ >= threshold + lied/stolen
            sum >= teamThreshold -> FinaleResult(
                type = FinaleType.CRACKED,
                title = "С трещиной",
                text = "Ты сдал. Кто-то — не ты — врал. Все получили результат. Один — с трещиной.",
                isSuccess = true
            )

            // 5. Почти — близко к порогу
            sum >= teamThreshold - 50 -> FinaleResult(
                type = FinaleType.ALMOST,
                title = "Почти",
                text = "Ты почти. Не хватило одной ночи. Или одной правды. Или одного человека.",
                isSuccess = false
            )

            // 6. Провал по предмету — минимальный параметр < 25
            minParam < 25 -> FinaleResult(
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
}
