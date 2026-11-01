package org.oncraft.social.engine

import kotlin.random.Random
import org.oncraft.social.model.SocialActionId
import org.oncraft.social.model.SocialActionSpec
import org.oncraft.social.model.SocialConfig
import org.oncraft.social.model.SocialEffect
import org.oncraft.social.model.SocialEffectTarget
import org.oncraft.stat.model.StatDelta
import org.oncraft.stat.model.StatId

/**
 * Stateless-движок social-системы.
 *
 * Кирпичи, не правила:
 *   - развернуть SocialEffect (с вилкой min/max) в конкретные StatDelta;
 *   - выбрать случайный параметр, если effect.statId == null.
 *   - resolve(action, ...) — склейка cost + effects + witness + risk.
 *
 * Не знает: что публиковать, как применять дельты.
 * Это решает SocialAdapter (шаг 6).
 *
 * Детерминизм: seeded Random приходит извне. Один и тот же seed
 * + одна и та же последовательность вызовов → одинаковый результат.
 * Глобальный Random НЕ используется (правило проекта для сети).
 */
object SocialEngine {

    /**
     * Развернуть effects с указанным target в список StatDelta.
     *
     * Для каждого effect:
     *   1. Если statId == null — выбирается элемент из activeStats
     *      по позиции rng.nextInt(activeStats.size).
     *   2. Значение выбирается в [minAmount..maxAmount] через rng.
     *      Если min == max — фиксированное значение, rng НЕ используется.
     *   3. Формируется StatDelta(statId, value).
     *
     * activeStats должен быть в детерминированном порядке — например,
     * результат StatSchema.activeParameters().map { it.id } (sorted by displayOrder).
     * HashSet сюда передавать нельзя: итерация не гарантирована между JVM.
     *
     * Effects с другим target игнорируются — caller вызывает метод
     * отдельно для SELF и TARGET.
     *
     * Если activeStats пуст, а effect.statId == null — effect пропускается.
     * Это конфиг-ошибка, но движок не крашит (правило проекта).
     */
    fun rollEffects(
        effects: List<SocialEffect>,
        target: SocialEffectTarget,
        activeStats: List<StatId>,
        rng: Random
    ): List<StatDelta> =
        effects
            .asSequence()
            .filter { it.target == target }
            .mapNotNull { effect ->
                val statId = effect.statId ?: pickRandomStat(activeStats, rng)
                    ?: return@mapNotNull null
                val value = rollValue(effect.minAmount, effect.maxAmount, rng)
                StatDelta(statId, value)
            }
            .toList()

    /**
     * Разрешить социальное действие: cost + effects + witness check.
     *
     * Алгоритм:
     *   1. cost.deltas — уже List<StatDelta>, берём как есть.
     *   2. effects → rollEffects для SELF и TARGET отдельно.
     *   3. WitnessResolver.resolve() — независимый ролл для каждого кандидата.
     *   4. Если witnesses.size >= requiredWitnesses → caughtFlag.
     *   5. Сборка SocialResult.
     *
     * @param action             описание действия (cost, effects, risk)
     * @param config             social-конфиг (defaultWitnessProbability)
     * @param activeStats        активные параметры в детерминированном порядке
     * @param candidateWitnessIds кто мог бы видеть действие (игроки + боты)
     * @param actorId            кто выполнил действие
     * @param targetId           на кого направлено (null для target-free)
     * @param systemId           система, где произошло действие
     * @param atTick             игровой тик
     * @param rng                seeded RNG
     *
     * @return SocialResult — дельты не применены, caller применяет через SocialAdapter
     */
    fun resolve(
        action: SocialActionSpec,
        config: SocialConfig,
        activeStats: List<StatId>,
        candidateWitnessIds: List<String>,
        actorId: String,
        targetId: String?,
        systemId: String?,
        atTick: Long,
        rng: Random
    ): SocialResult {
        // 1. Cost — уже List<StatDelta>, берём как есть
        val costDeltas = action.cost.deltas

        // 2. Effects → roll для SELF и TARGET
        val selfEffectDeltas = rollEffects(
            action.effects, SocialEffectTarget.SELF, activeStats, rng
        )
        val targetEffectDeltas = if (action.requiresTarget) {
            rollEffects(action.effects, SocialEffectTarget.TARGET, activeStats, rng)
        } else {
            emptyList()
        }

        // 3. Witness check
        val witnesses = WitnessResolver.resolve(
            candidateWitnessIds, actorId, rng, config.defaultWitnessProbability
        )

        // 4. Caught check
        val caughtFlag = when {
            action.risk.caughtFlag == null -> null
            witnesses.size >= action.risk.requiredWitnesses -> action.risk.caughtFlag
            else -> null
        }

        // 5. Сборка результата
        return SocialResult(
            action = action.id,
            actorId = actorId,
            targetId = targetId,
            costDeltas = costDeltas,
            selfEffectDeltas = selfEffectDeltas,
            targetEffectDeltas = targetEffectDeltas,
            witnesses = witnesses,
            caughtFlag = caughtFlag,
            atTick = atTick
        )
    }

    // ── internals ──

    private fun pickRandomStat(activeStats: List<StatId>, rng: Random): StatId? =
        if (activeStats.isEmpty()) null
        else activeStats[rng.nextInt(activeStats.size)]

    private fun rollValue(min: Int, max: Int, rng: Random): Int =
        if (min == max) min else rng.nextInt(min, max + 1)
}
