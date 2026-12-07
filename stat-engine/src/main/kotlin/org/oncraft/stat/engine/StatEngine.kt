package org.oncraft.stat.engine

import kotlin.random.Random
import org.oncraft.stat.model.RollOutcome
import org.oncraft.stat.model.StatConfig
import org.oncraft.stat.model.StatDelta
import org.oncraft.stat.model.StatId
import org.oncraft.stat.model.StatKind
import org.oncraft.stat.model.StatRoll
import org.oncraft.stat.model.StatRollSpec
import org.oncraft.stat.model.StatSchema

/**
 * Stateless-движок стат-системы.
 *
 * Кирпичи, не правила:
 *   - бросить кубик и получить StatRoll;
 *   - применить одну или несколько дельт к состоянию;
 *   - посчитать Σ активных параметров для агрегата.
 *
 * Не знает: какой параметр "++", какой "−", почему.
 * Это решает вызывающий (social-engine, activity-engine, content).
 *
 * Состояние — Map<StatId, Int>. Иммутабельно: applyDelta возвращает
 * новую Map, не мутирует вход.
 */
object StatEngine {

    /**
     * Бросок d[dieSize] с seeded RNG. Детерминирован при одинаковом seed.
     *
     * @param rng внешний Random. Никогда не используем глобальный — сеть
     *            требует одинаковых результатов у хоста и клиента.
     */
    fun roll(
        statId: StatId,
        spec: StatRollSpec,
        rng: Random
    ): StatRoll {
        val raw = rng.nextInt(1, spec.dieSize + 1)
        return resolveRoll(statId, raw, spec)
    }

    /**
     * Бросок с заданным raw. Для тестов и replay.
     *
     * raw клампится в 1..dieSize — вне диапазона означает ошибка
     * вызывающего, но движок не крашит (правило проекта).
     */
    fun resolveRoll(
        statId: StatId,
        raw: Int,
        spec: StatRollSpec
    ): StatRoll {
        val safeRaw = raw.coerceIn(1, spec.dieSize)

        val (result, outcome) = when {
            safeRaw <= spec.failMax ->
                spec.failPenalty to RollOutcome.FAIL

            safeRaw >= spec.critMin ->
                spec.critBonus to RollOutcome.CRIT

            else -> {
                val normalSlots = spec.critMin - spec.failMax - 1
                val offset = safeRaw - spec.failMax - 1
                val bonus = if (normalSlots <= 1) {
                    spec.minBonus
                } else {
                    val span = spec.maxBonus - spec.minBonus
                    spec.minBonus + (span * offset) / (normalSlots - 1)
                }
                bonus to RollOutcome.SUCCESS
            }
        }

        return StatRoll(
            raw = safeRaw,
            bonus = result,
            total = result,          // результат броска = то, что идёт к параметру
            outcome = outcome,
            statId = statId
        )
    }

    /**
     * Применить одну дельту. Иммутабельно.
     *
     * Границы: параметры не ограничены (могут расти неограниченно),
     * ресурсы клампятся в [min, max] из ResourceSchema.
     * Если id не найден — дельта игнорируется (конфиг-ошибка, не краш).
     */
    fun applyDelta(
        state: Map<StatId, Int>,
        delta: StatDelta,
        config: StatConfig
    ): Map<StatId, Int> {
        val current = state[delta.id] ?: startValueOf(delta.id, config) ?: return state
        val raw = current + delta.amount

        val bounded = when (kindOf(delta.id, config)) {
            StatKind.PARAMETER -> raw
            StatKind.RESOURCE, StatKind.MODIFIER -> {
                val spec = config.resources.findResource(delta.id)
                val min = spec?.min ?: Int.MIN_VALUE
                val max = spec?.max ?: Int.MAX_VALUE
                raw.coerceIn(min, max)
            }
            null -> raw
        }

        return state + (delta.id to bounded)
    }

    /** Применить список дельт последовательно. */
    fun applyDeltas(
        state: Map<StatId, Int>,
        deltas: List<StatDelta>,
        config: StatConfig
    ): Map<StatId, Int> =
        deltas.fold(state) { acc, d -> applyDelta(acc, d, config) }

    /**
     * Σ активных параметров. Для solo-игрока.
     *
     * Только PARAMETER. RESOURCE и MODIFIER не участвуют.
     * Активные — из schema.active. Отсутствующие в state → start.
     */
    fun aggregate(
        state: Map<StatId, Int>,
        config: StatConfig
    ): Int =
        config.schema.activeParameters().sumOf { spec ->
            state[spec.id] ?: spec.start
        }

    /**
     * Σ по команде. Для coop и для solo+боты.
     *
     * В solo: один элемент в списке. В coop: N.
     * Боты участвуют как отдельные участники.
     */
    fun aggregateTeam(
        states: List<Map<StatId, Int>>,
        config: StatConfig
    ): Int =
        states.sumOf { aggregate(it, config) }

    /**
     * Проверка: провалился ли игрок лично (параметр < personalFailBelow).
     *
     * Возвращает id параметров, упавших ниже личного порога.
     * Пустой список — игрок не провален.
     */
    fun personalFailures(
        state: Map<StatId, Int>,
        config: StatConfig
    ): List<StatId> =
        config.schema.activeParameters().mapNotNull { spec ->
            val value = state[spec.id] ?: spec.start
            val failBelow = spec.personalFailBelow
                ?: config.schema.defaultPersonalFailBelow
            if (value < failBelow) spec.id else null
        }

    // ── internals ──

    private fun kindOf(id: StatId, config: StatConfig): StatKind? =
        when {
            config.schema.findParameter(id) != null -> StatKind.PARAMETER
            else -> config.resources.findResource(id)?.kind
        }

    private fun startValueOf(id: StatId, config: StatConfig): Int? =
        config.schema.findParameter(id)?.start
            ?: config.resources.findResource(id)?.start
}
