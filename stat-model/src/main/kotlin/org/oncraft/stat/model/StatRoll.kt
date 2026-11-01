package org.oncraft.stat.model

/**
 * Результат броска. Immutable, сериализуемый.
 *
 * @param raw      значение кубика (1..dieSize)
 * @param bonus    применённый бонус (из StatRollSpec)
 * @param total    итог: raw + bonus, либо raw + critBonus / raw + failPenalty
 * @param outcome  исход (CRIT, SUCCESS, FAIL)
 * @param statId   к какому параметру относится (для логов и RNG seed)
 */
data class StatRoll(
    val raw: Int,
    val bonus: Int,
    val total: Int,
    val outcome: RollOutcome,
    val statId: StatId
)
