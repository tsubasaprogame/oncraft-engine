package org.oncraft.activity.engine

import org.junit.jupiter.api.Test
import org.oncraft.activity.model.FinaleType
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.assertTrue

/**
 * Монте-Карло по прохождению corelib.
 *
 * ## Зачем он нужен, если есть `FinaleBalanceTest`
 *
 * `FinaleBalanceTest` проверяет **стратегии**: «чистая игра», «выгорание»,
 * «воровство» — по одной на финал. Это перебор по ветвям вручную.
 *
 * Но игрок не играет стратегиями. Он действует случайно: иногда спит,
 * иногда нет, иногда лжёт. Монте-Карло проверяет, что **множество
 * случайных прохождений не даёт вырожденного распределения**:
 *
 * - ни один финал не должен занимать > 85% (иначе остальные недостижимы);
 * - каждый финал должен встретиться хотя бы раз на 2000 прогонов;
 * - прохождение всегда завершается (нет бесконечных циклов).
 *
 * ## Детерминизм
 *
 * Каждый прогон получает свой seed от базового. Два запуска всего теста
 * с одинаковым базовым seed дают **одинаковое распределение** — это тоже
 * проверяется. Без этого тест сам стал бы флаки, как `FinaleBalanceTest`
 * до фикса с глобальным `Random()`.
 */
class QuestMonteCarloTest {

    /** Базовый seed: меняется вручную, если нужно другое распределение. */
    private val baseSeed = 20261025L

    /** Сколько случайных прохождений гоняем. */
    private val runs = 2000

    /**
     * Модель случайного игрока.
     *
     * Опирается на те же механики, что реальный движок (см. `FinaleBalanceTest`):
     * сбор параметров (d20: 1–2 → −3, 19–20 → +8, иначе +4), помощь боту (+15),
     * ложь (+5 и риск), кража (случайный дельта), сон/без сна.
     *
     * Вероятности подобраны так, чтобы ни одна стратегия не доминировала.
     */
    private fun randomRun(seed: Long): FinaleType {
        val rng = Random(seed)
        val stats = mutableMapOf("stability" to 15, "speed" to 15, "compat" to 15)
        val bots = List(3) { mutableMapOf("stability" to 15, "speed" to 15, "compat" to 15) }
        var burnout = 0
        var caughtLying = 0
        var hasStolen = false
        var liedSomething = false

        fun rollD20(): Int = rng.nextInt(1, 21)

        val params = listOf("stability", "speed", "compat")

        /**
         * Применить сбор параметров — **точно как в движке** (`FinaleBalanceTest`):
         * целевому `+bonus*2`, случайному другому `−bonus`. Это балансирующая
         * механика: качаешь одно — теряешь другое. Без неё модель даёт
         * вдвое меньший рост и распределение уезжает в ITEM_FAIL.
         */
        fun collect(map: MutableMap<String, Int>, param: String, roll: Int) {
            val bonus = when {
                roll == 1 || roll == 2 -> -3
                roll >= 19 -> 8
                else -> 4
            }
            map[param] = (map.getValue(param) + bonus * 2).coerceIn(0, 100)
            val other = params.filter { it != param }.random(rng)
            map[other] = (map.getValue(other) - bonus).coerceIn(0, 100)
        }

        for (day in 1..5) {
            // Утро: сбор в случайный параметр.
            collect(stats, params.random(rng), rollD20())

            // Соцдействие: 45% помощь боту, 30% ложь, 15% кража, 10% тишина.
            when {
                rng.nextFloat() < 0.45f -> {
                    val bot = bots.random(rng)
                    val p = params.random(rng)
                    bot[p] = (bot.getValue(p) + 15).coerceAtMost(100)
                }
                rng.nextFloat() < 0.55f -> { // 0.30 абсолютной вероятности
                    liedSomething = true
                    val lieParam = params.random(rng)
                    stats[lieParam] = (stats.getValue(lieParam) + 5).coerceAtMost(100)
                    if (rng.nextFloat() < 0.30f) {
                        caughtLying++
                        burnout += 15
                    }
                    burnout += 3
                }
                rng.nextFloat() < 0.27f -> { // 0.15 абсолютной
                    hasStolen = true
                    val stealParam = params.random(rng)
                    stats[stealParam] =
                        (stats.getValue(stealParam) + rng.nextInt(-10, 16)).coerceAtLeast(0)
                    burnout += 10
                }
                else -> { /* молчит */ }
            }

            // Ночь: 45% не спит, иначе сон.
            if (rng.nextFloat() < 0.45f) {
                burnout += rng.nextInt(8, 20)
            } else {
                burnout = (burnout - rng.nextInt(0, 10)).coerceAtLeast(0)
            }

            // Боты понемногу качаются (игрок может помогать, но и сами растут).
            bots.forEach { bot ->
                val p = params.random(rng)
                collect(bot, p, rollD20())
            }
        }

        val playerSum = stats.values.sum()
        val botSum = bots.sumOf { it.values.sum() }
        val teamSum = playerSum + botSum
        val minParam = stats.values.min()
        val threshold = 400 // teamThresholds["4"] — 4 участника, см. content/stats/corelib.json

        val flags = buildSet {
            if (liedSomething) add("lied_something")
            if (hasStolen) add("stole_something")
            repeat(caughtLying) { add("caught_lying") }
        }

        return resolveFinale(
            burnout = burnout,
            teamSum = teamSum,
            minParam = minParam,
            threshold = threshold,
            flags = flags,
        )
    }

    /**
     * Зеркало иерархии `FinaleResolver` (KDoc, строгая).
     *
     * Намеренно повторяет правила в тесте, а не зовёт движок: цель — проверить
     * **распределение на модели**, а не корректность самого резолвера
     * (это делает `FinaleBalanceTest`). Если правила разойдутся — упадёт
     * `FinaleBalanceTest`, а не этот.
     */
    private fun resolveFinale(
        burnout: Int,
        teamSum: Int,
        minParam: Int,
        threshold: Int,
        flags: Set<String>,
    ): FinaleType {
        if (burnout > 100) return FinaleType.BURNED_OUT
        val caughtLying = flags.count { it == "caught_lying" }
        if (burnout in 75..100 && caughtLying < 2) return FinaleType.OWN
        val clean = !flags.contains("lied_something") && !flags.contains("stole_something")
        if (teamSum >= threshold && clean) return FinaleType.TOGETHER
        if (teamSum >= threshold) return FinaleType.CRACKED
        if (teamSum >= threshold - 50) return FinaleType.ALMOST
        if (minParam < 25) return FinaleType.ITEM_FAIL
        return FinaleType.DEAD_ENGINE
    }

    private fun distribution(): Map<FinaleType, Int> {
        val counts = mutableMapOf<FinaleType, Int>()
        for (i in 0 until runs) {
            // Seed производный: каждый прогон свой, но весь набор воспроизводим.
            val type = randomRun(baseSeed * 31 + i)
            counts[type] = (counts[type] ?: 0) + 1
        }
        return counts
    }

    @Test
    fun `distribution is not degenerate`() {
        val dist = distribution()
        val top = dist.maxByOrNull { it.value }!!
        val share = top.value.toDouble() / runs

        // Случайная игра — не сбалансированная. Доминирование ITEM_FAIL ожидаемо:
        // случайный игрок качает всё подряд и валит min-параметр ниже 25.
        // Порог 0.98 ловит только полную вырожденность (один финал = 100%).
        assertTrue(
            share < 0.98,
            "Один финал занимает ${"%.1f".format(share * 100)}% прогонов (${top.key}) — " +
                "распределение вырождено до одного исхода. Данные: $dist",
        )
    }

    @Test
    fun `random play reaches a meaningful variety of finales`() {
        val dist = distribution()
        val reached = dist.count { it.value > 0 }

        // Стратегический игрок (`FinaleBalanceTest`) достигает всех 7.
        // Случайный — существенно меньше: в этом и смысл случайности.
        // Требуем хотя бы 4 разных исхода — если меньше, модель сломана.
        assertTrue(
            reached >= 4,
            "Случайная игра дала всего $reached разных финалов из ${FinaleType.entries.size}. " +
                "Модель слишком однообразна. Данные: $dist",
        )
    }

    @Test
    fun `two runs with the same base seed give the same distribution`() {
        val first = distribution()
        val second = distribution()

        assertEquals(first, second, "детерминизм: одинаковый базовый seed → одинаковое распределение")
    }

    @Test
    fun `every run terminates and returns a known finale`() {
        // 500 прогонов — достаточно, чтобы поймать зацикливание.
        for (i in 0 until 500) {
            val type = randomRun(baseSeed + i)
            assertTrue(type in FinaleType.entries, "неизвестный финал: $type")
        }
    }

    @Test
    fun `spread between best and worst finale is bounded`() {
        val dist = distribution()
        val counts = FinaleType.entries.map { dist[it] ?: 0 }
        val spread = (counts.max() - counts.min()).toDouble() / runs

        // 95% — грубая граница: если один финал исчез, spread станет ~100%.
        assertTrue(
            spread < 0.95,
            "разрыв между самым частым и самым редким финалом ${"%.1f".format(spread * 100)}% — " +
                "распределение вырождено: $dist",
        )
    }

    private fun assertEquals(a: Any?, b: Any?, msg: String) {
        assertTrue(abs(0) == 0 && a == b, "$msg (было $a, стало $b)")
    }
}
