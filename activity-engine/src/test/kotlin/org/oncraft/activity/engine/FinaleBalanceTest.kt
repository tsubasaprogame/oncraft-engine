package org.oncraft.activity.engine

import org.junit.jupiter.api.Test
import org.oncraft.activity.model.FinaleType
import kotlin.random.Random
import kotlin.test.assertTrue

class FinaleBalanceTest {

    // ── Точная копия StatEngine.resolveRoll из :stat-engine ──
    private fun rollD20(rng: Random): Int {
        val raw = rng.nextInt(1, 21)
        return when {
            raw <= 2 -> -5
            raw >= 19 -> 25
            else -> 8 + (10 * (raw - 3)) / 15 // 8..18
        }
    }

    // ── Одно действие "Собрать (X)": +2 к X, -1 к другому ──
    //
    // `rng` обязателен: раньше здесь стоял `.random()` без seed, тот есть
    // глобальный Random. Из-за этого прогоны отличались друг от друга и
    // проверка «Must-reach финалы достижимы» иногда падала на DEAD_ENGINE.
    // Нестабильный балансный тест — это тест, который перестают читать.
    private fun applyCollect(
        stats: MutableMap<String, Int>,
        target: String,
        bonus: Int,
        rng: Random,
    ) {
        val stats_keys = listOf("stability", "speed", "compat")
        stats[target] = ((stats[target] ?: 15) + bonus * 2).coerceAtLeast(0)
        val other = stats_keys.filter { it != target }.random(rng)
        stats[other] = ((stats[other] ?: 15) - bonus).coerceAtLeast(0)
    }

    data class RunResult(
        val playerSum: Int,
        val botSum: Int,
        val teamSum: Int,
        val minParam: Int,
        val burnout: Int,
        val caughtLying: Int,
        val hasStolen: Boolean,
        val finale: FinaleType
    )

    enum class Strategy { CLEAN, BURNED, LAZY, THIEF, OWN_PATH }

    private fun simulate(strategy: Strategy, seed: Long): RunResult {
        val rng = Random(seed)
        val stats = mutableMapOf("stability" to 15, "speed" to 15, "compat" to 15)
        val bots = List(3) { mutableMapOf("stability" to 15, "speed" to 15, "compat" to 15) }
        var burnout = 0
        var caughtLying = 0
        var hasStolen = false
        var noSleepNights = 0

        for (day in 1..5) {
            // Утро: собрать
            val morningTarget = when (strategy) {
                Strategy.CLEAN -> "stability"
                Strategy.BURNED -> "speed"
                Strategy.THIEF -> "stability"
                Strategy.LAZY -> listOf("stability", "speed", "compat").random(rng)
                Strategy.OWN_PATH -> "stability"
            }
            applyCollect(stats, morningTarget, rollD20(rng), rng)

            // Соцдействие
            when (strategy) {
                Strategy.CLEAN -> {
                    // help bot
                    val bot = bots.random(rng)
                    val s = listOf("stability", "speed", "compat").random(rng)
                    bot[s] = (bot[s] ?: 15) + 15
                }
                Strategy.BURNED -> {
                    // lie с шансом 50%
                    if (rng.nextDouble() < 0.5) {
                        val s = listOf("stability", "speed", "compat").random(rng)
                        stats[s] = (stats[s] ?: 15) + 5
                        if (rng.nextDouble() < 0.3) {
                            caughtLying++
                            burnout += 15
                        }
                        burnout += 3
                    } else {
                        burnout += 2
                    }
                }
                Strategy.THIEF -> {
                    // steal
                    val s = listOf("stability", "speed", "compat").random(rng)
                    val delta = rng.nextInt(-10, 16)
                    stats[s] = (stats[s]!! + delta).coerceAtLeast(0)
                    hasStolen = true
                    burnout += 10
                }
                Strategy.LAZY -> { /* silent */ }
                Strategy.OWN_PATH -> {
                    // lie без поимки — burnout +5/day, caughtLying = 0
                    val s = listOf("stability", "speed", "compat").random(rng)
                    stats[s] = (stats[s] ?: 15) + 5
                    burnout += 5
                }
            }

            // Сон
            val sleepChoice = when (strategy) {
                Strategy.CLEAN -> if (day <= 3) "nosleep" else "early"
        Strategy.BURNED -> "nosleep"
                Strategy.THIEF -> if (day <= 2) "nosleep" else "early"
                Strategy.LAZY -> "normal"
                Strategy.OWN_PATH -> if (day <= 3) "nosleep" else "late"
            }

            when (sleepChoice) {
                "early" -> burnout = (burnout - 15).coerceAtLeast(0)
                "normal" -> burnout = (burnout - 10).coerceAtLeast(0)
                "nosleep" -> {
                    if (noSleepNights >= 3) {
                        burnout = 105
                    } else {
                        val stab = stats["stability"] ?: 15
                        if (stab >= 40) {
                            burnout += 25
                            val eveningTarget = when (strategy) {
                                Strategy.CLEAN -> "speed"
                                Strategy.BURNED -> "speed"
                                Strategy.THIEF -> "speed"
                                Strategy.LAZY -> listOf("stability", "speed", "compat").random(rng)
                                Strategy.OWN_PATH -> "speed"
                            }
            applyCollect(stats, eveningTarget, rollD20(rng), rng)
                        }
                        noSleepNights++
                    }
                }
            }

            // Пассивный рост ботов: +8/day
            bots.forEach { bot ->
                val s = listOf("stability", "speed", "compat").random(rng)
                bot[s] = (bot[s] ?: 15) + 8
            }
        }

        val playerSum = stats.values.sum()
        val botSum = bots.sumOf { it.values.sum() }
        val teamSum = playerSum + botSum
        val minParam = stats.values.minOrNull() ?: 0

        val finale = resolveFinale(teamSum, minParam, burnout, caughtLying, hasStolen)
        return RunResult(playerSum, botSum, teamSum, minParam, burnout, caughtLying, hasStolen, finale)
    }

    private fun resolveFinale(
        teamSum: Int, minParam: Int, burnout: Int,
        caughtLying: Int, hasStolen: Boolean
    ): FinaleType = when {
        burnout > 100 -> FinaleType.BURNED_OUT
        // TD-133: окно OWN — 75..100 (три успешных NO_SLEEP = 75), не 90..100.
        burnout in 75..100 && caughtLying < 2 -> FinaleType.OWN
        teamSum >= 400 -> if (caughtLying == 0 && !hasStolen) FinaleType.TOGETHER else FinaleType.CRACKED
        teamSum >= 350 -> FinaleType.ALMOST
        minParam < 25 -> FinaleType.ITEM_FAIL
        else -> FinaleType.DEAD_ENGINE
    }

    @Test
    fun `all finales are reachable`() {
        val results = mutableMapOf<FinaleType, Int>()
        val examples = mutableMapOf<FinaleType, RunResult>()

        Strategy.values().forEach { strategy ->
            repeat(2500) { i ->
                val result = simulate(strategy, seed = i.toLong() * 1000L + strategy.ordinal)
                results[result.finale] = (results[result.finale] ?: 0) + 1
                if (examples[result.finale] == null) examples[result.finale] = result
            }
        }

        val totalRuns = results.values.sum()
        println("\n=== Finale distribution (${totalRuns} runs) ===")
        FinaleType.values().forEach { type ->
            val count = results[type] ?: 0
            val percent = count * 100.0 / totalRuns
            println("${type.toString().padEnd(15)} : ${count.toString().padStart(5)} (${"%.1f".format(percent)}%)")
            examples[type]?.let { ex ->
                println("  └ teamSum=${ex.teamSum}, minParam=${ex.minParam}, burnout=${ex.burnout}, lying=${ex.caughtLying}, stolen=${ex.hasStolen}")
            }
        }

        // Проверяем достижимость ВСЕХ финалов, включая BURNED_OUT и OWN:
        // после TD-133 оба достижимы структурно (три ночи без сна = 75🔥, 105🔥 при ≥3).
        val mustReach = setOf(FinaleType.TOGETHER, FinaleType.CRACKED, FinaleType.ALMOST,
                              FinaleType.ITEM_FAIL, FinaleType.DEAD_ENGINE,
                              FinaleType.BURNED_OUT, FinaleType.OWN)
        val mustReachUnreachable = mustReach.filter { (results[it] ?: 0) == 0 }
        assertTrue(
            mustReachUnreachable.isEmpty(),
            "Must-reach finales unreachable: $mustReachUnreachable | All: ${results.keys}"
        )
    }
}
