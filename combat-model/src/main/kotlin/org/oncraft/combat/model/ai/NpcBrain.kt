package org.oncraft.combat.model.ai

import org.oncraft.world.model.NpcGoal

/**
 * TD-81 (Utility AI, этап 6.1): единая точка решения для всех NPC.
 *
 * Алгоритм:
 *  1. Для каждого consideration: `score(ctx) * role.weight(type)`.
 *  2. Argmax по взвешенному score.
 *  3. Гистерезис (Q2/Q3): если текущий goal уже выбран рассмотрением с
 *     `score >= maxScore - HYSTERESIS` — оставляем текущий goal (антидрожание).
 *  4. Tie-break — по [ConsiderationType.ordinal] (детерминированно).
 *  5. Fallback: все score = 0 и нет текущего goal → Idle + warn.
 *
 * ВАЖНО: `decide` возвращает ТОЛЬКО [NpcGoal]. Вся stateful-обвязка
 * (throttling, lastWaypointGoal, phaseStartTick, isFleeing) остаётся в NpcBehavior.update.
 */
object NpcBrain {

    /** Порог гистерезиса (Q2): оставляем текущий goal, если он не хуже лучшего на столько. */
    const val HYSTERESIS: Float = 0.1f

    /** Все рассмотрения (порядок не важен — tie-break по ordinal). */
    private val considerations: List<Consideration> = listOf(
        TradeConsideration,
        FleeConsideration,
        PursueConsideration,
        PatrolConsideration,
        DefendConsideration,
        IdleConsideration
    )

    /**
     * Включить/выключить debug-логирование top-3.
     *
     * По умолчанию **выключено**: лог идёт на каждый тик решения для каждого
     * NPC — при 50 NPC в системе это тысячи строк в секунду.
     * Включать — `-Doncraft.debug.npcBrain=true`.
     */
    var debugEnabled: Boolean =
        System.getProperty("oncraft.debug.npcBrain", "false").toBoolean()

    /**
     * Выбрать goal для NPC.
     *
     * @param ctx снимок окружения (включая `currentGoal` для гистерезиса)
     * @param logger опциональный приёмник debug-строк. null → NpcBrainLog (stdout).
     */
    fun decide(ctx: NpcContext, logger: ((String) -> Unit)? = null): NpcGoal =
        decideWith(considerations, ctx, logger ?: NpcBrainLog::log)

    /**
     * Ядро алгоритма с произвольным набором considerations (для тестов и будущей конфигурации).
     */
    internal fun decideWith(
        considerations: List<Consideration>,
        ctx: NpcContext,
        logger: ((String) -> Unit)? = null
    ): NpcGoal {
        val scored = considerations
            .map { c -> c to (c.score(ctx) * ctx.self.role.weight(c.type)) }
            .filter { (_, s) -> s > 0f }

        // Fallback: всё неактуально.
        if (scored.isEmpty()) {
            val fallback = IdleConsideration.propose(ctx) ?: NpcGoal.Idle
            ensureWarn(logger, "no active considerations for ${ctx.self.ship.shipId} (role=${ctx.self.role}) → Idle")
            return fallback
        }

        // Tie-break: больший score, при равенстве — меньший ordinal (детерминированно).
        val best = scored.maxWithOrNull(
            compareBy<Pair<Consideration, Float>> { it.second }
                // maxWith выбирает максимальный элемент, поэтому для меньшего ordinal
                // нужен обратный вторичный компаратор.
                .thenByDescending { it.first.type.ordinal }
        )!! // scored непустой

        val maxScore = best.second

        // Гистерезис (Q2/Q3): текущий goal, если его рассмотрение достаточно близко к лучшему.
        val currentConsideration = considerationFor(considerations, ctx.currentGoal)
        if (currentConsideration != null) {
            val currentWeighted = scored.firstOrNull { (c, _) -> c.type == currentConsideration.type }?.second
            if (currentWeighted != null && currentWeighted >= maxScore - HYSTERESIS) {
                // Оставляем текущий goal — propose текущего рассмотрения.
                val kept = currentConsideration.propose(ctx)
                if (kept != null) {
                    logTop(ctx, scored, logger, chosen = currentConsideration.type, kept = true)
                    return kept
                }
            }
        }

        val chosen = best.first
        logTop(ctx, scored, logger, chosen = chosen.type, kept = false)
        return chosen.propose(ctx) ?: (IdleConsideration.propose(ctx) ?: NpcGoal.Idle)
    }

    /** Какое рассмотрение соответствует goal (для гистерезиса). null — goal «не из этой системы». */
    private fun considerationFor(considerations: List<Consideration>, goal: NpcGoal): Consideration? =
        considerations.firstOrNull { c -> c.canOwn(goal) }

    private fun ensureWarn(logger: ((String) -> Unit)?, msg: String) {
        val line = "[NpcBrain][WARN] $msg"
        if (logger != null) logger(line) else NpcBrainLog.log(line)
    }

    private fun logTop(
        ctx: NpcContext,
        scored: List<Pair<Consideration, Float>>,
        logger: ((String) -> Unit)?,
        chosen: ConsiderationType,
        kept: Boolean
    ) {
        if (!debugEnabled) return
        // TD-80 debug: логировать WaitAt для диагностики CATCH_COOLDOWN
        val currentGoal = ctx.currentGoal
        if (currentGoal is org.oncraft.world.model.NpcGoal.WaitAt) {
            val remaining = currentGoal.untilTick - ctx.tick
            if (remaining > 0) {
                val waitMsg = "[NpcBrain] ${ctx.self.ship.shipId} WaitAt until=${currentGoal.untilTick} remaining=$remaining chosen=$chosen"
                if (logger != null) logger(waitMsg) else NpcBrainLog.log(waitMsg)
            }
        }
        // TD-81: приглушаем — top-3 раз в 15 тиков (не каждый).
        if (ctx.tick % 15L != 0L) return
        val top3 = scored
            .sortedWith(compareByDescending<Pair<Consideration, Float>> { it.second }
                .thenBy { it.first.type.ordinal })
            .take(3)
            .joinToString(", ") { (c, s) -> "${c.type}=${"%.2f".format(s)}" }
        val line = "[NpcBrain] ${ctx.self.ship.shipId} role=${ctx.self.role} " +
            "chosen=$chosen${if (kept) "(kept)" else ""} top3=[$top3]"
        if (logger != null) logger(line) else NpcBrainLog.log(line)
    }
}
