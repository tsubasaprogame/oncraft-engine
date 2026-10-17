package org.oncraft.social.engine

import kotlin.random.Random

/**
 * Резолвер свидетелей социального действия.
 *
 * Чистая функция вероятности. Не знает ни про сессию, ни про ботов,
 * ни про InstanceRegistry — только candidateIds + RNG + probability.
 *
 * Источник candidateIds — ответственность вызывающего (SocialAdapter).
 * В solo: игрок + временный пул ботов. В coop: живые игроки + боты.
 *
 * Алгоритм:
 *   1. Исключить actorId из кандидатов (нельзя свидетельствовать против себя).
 *   2. Для каждого кандидата — независимый ролл rng.nextDouble() < probability.
 *   3. Вернуть список тех, кто прошёл ролл. Порядок сохраняется.
 *
 * Детерминизм: seeded RNG. Один и тот же seed + одинаковый порядок
 * candidateIds → одинаковый результат. Порядок candidateIds должен быть
 * стабильным (List, не Set — Set не гарантирует итерацию между JVM).
 *
 * Порог requiredWitnesses проверяется в SocialEngine.resolve:
 * WitnessResolver возвращает всех прошедших ролл, решение "поймали/нет" —
 * это семантика выше уровнем.
 */
object WitnessResolver {

    /**
     * @param candidateIds кто мог бы видеть действие (id игроков/ботов/NPC)
     * @param actorId      кто выполнял действие — исключается из кандидатов
     * @param rng          seeded RNG
     * @param probability  вероятность, что каждый кандидат "увидел" (0.0..1.0)
     *
     * @return id тех, кто прошёл ролл. Может быть пустым.
     */
    fun resolve(
        candidateIds: List<String>,
        actorId: String,
        rng: Random,
        probability: Double
    ): List<String> {
        if (candidateIds.isEmpty()) return emptyList()
        if (probability <= 0.0) return emptyList()
        if (probability >= 1.0) {
            return candidateIds.filter { it != actorId }
        }

        val result = mutableListOf<String>()
        for (id in candidateIds) {
            if (id == actorId) continue
            if (rng.nextDouble() < probability) result += id
        }
        return result
    }
}
