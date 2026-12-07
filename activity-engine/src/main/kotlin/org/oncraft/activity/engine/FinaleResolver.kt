package org.oncraft.activity.engine

import org.oncraft.activity.model.ActiveActivity
import org.oncraft.activity.model.FinaleResult
import org.oncraft.activity.model.FinaleType
import org.oncraft.stat.model.StatConfig

/**
 * Разрешение финала квеста.
 *
 * Принимает ActiveActivity (questStats + botStats) и StatConfig,
 * вычисляет Σ активных параметров команды и определяет тип финала.
 *
 * Жёсткая иерархия (от высшего к низшему):
 *   1. BURNED_OUT    — burnout > 100
 *   2. OWN           — burnout 75..100 + caught_lying < 2
 *   3. TOGETHER      — teamSum >= threshold + clean (0 лжей, 0 краж)
 *   4. CRACKED       — teamSum >= threshold + lied/stolen
 *   5. ALMOST        — teamSum >= threshold - 50
 *   6. ITEM_FAIL     — min(param игрока) < 25
 *   7. DEAD_ENGINE   — fallback
 */
object FinaleResolver {

    /**
     * Пороги выгорания — вынесены из тела, а не зашиты числами.
     *
     * Раньше `burnout > 100` и `burnout in 75..100` стояли литералами
     * в середине метода, а `BURNOUT_LETHAL = 105` живёт в `ActivityEngine`.
     * Три числа в трёх местах — и любое расхождение меняет финал молча.
     */
    private const val BURNOUT_LETHAL_THRESHOLD = 100

    /** Окно OWN: три ночи без сна без двойной поимки (TD-133). */
    private val OWN_BURNOUT_RANGE = 75..100

    /** Два и более попадания на лжи — OWN больше не выдаётся. */
    private const val OWN_MAX_CATCHES = 2

    /**
     * Разрешить финал по состоянию квеста.
     *
     * @param active          ActiveActivity с questStats + botStats
     * @param statConfig      StatConfig для определения активных параметров
     * @param teamThreshold   порог для команды (из StatSchema.teamThresholds[4])
     * @param playerFlags     флаги игрока из PlayerState (caught_lying, caught_stealing и т.д.)
     *
     * @return FinaleResult — тип, заголовок, текст, isSuccess
     */
    fun resolve(
        active: ActiveActivity,
        statConfig: StatConfig,
        teamThreshold: Int,
        playerFlags: Set<String> = emptySet()
    ): FinaleResult {
        try {
            val activeParams = statConfig.schema.activeParameters()
            if (activeParams.isEmpty()) return createResultByType(FinaleType.DEAD_ENGINE)

            val playerSum = activeParams.sumOf { active.questStats[it.id.raw] ?: it.start }

            // ЗАЩИТА: если botStats null, считаем как 0
            val safeBotStats = active.botStats ?: emptyMap()
            val botSum = safeBotStats.values.sumOf { bot ->
                activeParams.sumOf { bot[it.id.raw] ?: it.start }
            }
            val teamSum = playerSum + botSum

            val playerMinParam = activeParams.minOf { active.questStats[it.id.raw] ?: it.start }

            val burnout = active.questStats["burnout"] ?: 0
            val caughtLyingCount = playerFlags.count { it == "caught_lying" }
            // TD-127: скрытые флаги — даже если не поймали, факт действия считается
            val hasLied = playerFlags.contains("lied_something") || playerFlags.contains("caught_lying")
            val hasStolen = playerFlags.contains("stole_something") || playerFlags.contains("caught_stealing")
            val isClean = !hasLied && !hasStolen

            val statsDetails = "Команда: $teamSum / $teamThreshold | Мин. параметр: $playerMinParam | Выгорание: $burnout"

            // Приоритеты
            if (burnout > BURNOUT_LETHAL_THRESHOLD) {
                return createResultByType(FinaleType.BURNED_OUT).copy(details = statsDetails)
            }
            // TD-133: порог OWN 90..100 был структурно недостижим:
            // единственные источники burnout — NO_SLEEP (+25/ночь, max 3 → 75)
            // и поимка (+20). Между 75 и 105 нет ни одного шага. Окно 75..100:
            // OWN = «три ночи без сна и без двойной поимки».
            if (burnout in OWN_BURNOUT_RANGE && caughtLyingCount < OWN_MAX_CATCHES) {
                return createResultByType(FinaleType.OWN).copy(details = statsDetails)
            }

            if (teamSum >= teamThreshold) {
                return if (isClean) createResultByType(FinaleType.TOGETHER).copy(details = statsDetails)
                else createResultByType(FinaleType.CRACKED).copy(details = statsDetails)
            }

            if (teamSum >= teamThreshold - 50) return createResultByType(FinaleType.ALMOST).copy(details = statsDetails)
            if (playerMinParam <= 0) return createResultByType(FinaleType.ITEM_FAIL).copy(details = statsDetails)

            return createResultByType(FinaleType.DEAD_ENGINE).copy(details = statsDetails)
        } catch (e: Exception) {
            println("!!! ОШИБКА В FINALERESOLVER: ${e.stackTraceToString()}")
            return createResultByType(FinaleType.DEAD_ENGINE)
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
