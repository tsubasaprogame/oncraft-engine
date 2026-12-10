package org.oncraft.minigame.bomber

import org.oncraft.minigame.model.Minigame
import org.oncraft.minigame.model.MinigameOutcome

/**
 * SR2 «Бомбер»: бомбардировка города с учётом ветра.
 *
 * ## Правила живут в конфиге, не здесь
 *
 * Карта, типы урона, диапазоны сноса, бюджет топлива, hazard-сектор —
 * всё в [BomberConfig]. Здесь только арифметика: сместить сектор, списать
 * снаряд, посчитать снос, проверить победу. Это и есть доказательство
 * выразимости: если правила такого вида «Бомбера» умещаются в данные,
 * остальные квесты SR2 тоже умещаются.
 *
 * ## Детерминизм
 *
 * Ветер считается хешем от `(seedSalt, номер смены)`, а не `Random`.
 * Значит одинаковый seed даёт одинаковый ветер, и реплей совпадает.
 */
object BomberGame : Minigame<BomberConfig, BomberState, BomberMove> {

    override val gameId: String = "bomber"

    override fun initial(config: BomberConfig, seed: Long): BomberState {
        val wind = windAt(config, seed, 0)
        return BomberState(
            x = config.startX,
            y = config.startY,
            fuel = config.moveFuel * 10,
            ammo = config.ammo,
            windSpeed = wind,
            tick = 0,
            nextWindChangeTick = config.windChangeMinTicks,
            lastWindSeed = 0L,
        )
    }

    override fun legalMoves(state: BomberState, config: BomberConfig): List<BomberMove> {
        if (outcome(state, config) != null) return emptyList()

        val moves = mutableListOf<BomberMove>()
        if (state.fuel >= config.moveFuel) {
            listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1).forEach { (dx, dy) ->
                if (config.inBounds(state.x + dx, state.y + dy)) {
                    moves += BomberMove.Move(dx, dy)
                }
            }
        }
        state.ammo.forEach { (type, count) ->
            if (count > 0) moves += BomberMove.Shoot(type)
        }
        moves += BomberMove.Wait()
        return moves
    }

    override fun apply(state: BomberState, move: BomberMove, config: BomberConfig): BomberState {
        if (outcome(state, config) != null) return state
        return when (move) {
            is BomberMove.Move -> applyMove(state, move, config)
            is BomberMove.Shoot -> applyShoot(state, move, config)
            is BomberMove.Wait -> advance(state.copy(tick = state.tick + move.ticks.coerceAtLeast(0)), config)
        }
    }

    /**
     * Победа — все секторы обработаны уроном.
     *
     * Проверяется не «снаряды кончились», а именно состояние карты: сектор
     * без урона остаётся целью, даже если снаряды ещё есть.
     */
    override fun outcome(state: BomberState, config: BomberConfig): MinigameOutcome? {
        if (state.lost != null) return MinigameOutcome.Lose
        if (allDestroyed(state, config)) return MinigameOutcome.Win
        // Без снарядов продолжать нечем: цель — разрушить секторы, а урона
        // больше нет. Топливо здесь не спасает — долететь можно,
        // а бомбить нечем. Без этого условия шаг квеста завис бы
        // в состоянии «игра идёт», в котором игрок ничего не может.
        if (state.outOfAmmo()) return MinigameOutcome.Lose
        return null
    }

    /** Все секторы карты обработаны. */
    private fun allDestroyed(state: BomberState, config: BomberConfig): Boolean =
        (0 until config.height).all { y ->
            (0 until config.width).all { x -> (x to y) in state.destroyed }
        }

    private fun applyMove(state: BomberState, move: BomberMove.Move, config: BomberConfig): BomberState {
        // Только соседние секторы: телепорт по карте сломал бы смысл топлива.
        val manhattan = kotlin.math.abs(move.dx) + kotlin.math.abs(move.dy)
        if (manhattan != 1) return state
        val nx = state.x + move.dx
        val ny = state.y + move.dy
        if (!config.inBounds(nx, ny)) return state
        if (state.fuel < config.moveFuel) return state

        val moved = state.copy(x = nx, y = ny, fuel = state.fuel - config.moveFuel, tick = state.tick + config.moveTicks)
        return advance(moved, config)
    }

    private fun applyShoot(state: BomberState, move: BomberMove.Shoot, config: BomberConfig): BomberState {
        val left = state.ammoOf(move.damageType)
        if (left <= 0) return state

        val spent = state.copy(
            ammo = state.ammo + (move.damageType to left - 1),
            tick = state.tick + config.shotTicks,
        )

        // Hazard: взрыв этим типом здесь = мгновенное поражение.
        if (config.isHazard(state.x, state.y, move.damageType)) {
            return spent.copy(lost = "hazard:${move.damageType}@${state.x},${state.y}")
        }

        val cell = state.x to state.y
        val accepted = move.damageType in config.damageTypesAt(state.x, state.y)

        if (config.noDoubleHit && cell in state.destroyed) {
            // Повторный удар по уже разрушенному сектору бесполезен,
            // но снаряд всё равно потрачен — иначе игрок мог бы «хранить»
            // выстрел, зная, что он бесполезен.
            return advance(spent, config)
        }

        val destroyed = if (accepted) state.destroyed + cell else state.destroyed
        return advance(spent.copy(destroyed = destroyed), config)
    }

    /**
     * Продвинуть время и, если пришло время, сменить ветер.
     *
     * Смена ветра — по `nextWindChangeTick`, а не по случайному шансу
     * на каждом тике: иначе ветер мог бы не смениться ни разу за партию,
     * и правило «не чаще N тиков» превратилось бы в «когда повезёт».
     */
    private fun advance(state: BomberState, config: BomberConfig): BomberState {
        var current = state
        while (current.tick >= current.nextWindChangeTick) {
            val changeNumber = current.lastWindSeed + 1
            val wind = windAt(config, config.seedSalt, changeNumber)
            current = current.copy(
                windSpeed = wind,
                lastWindSeed = changeNumber,
                nextWindChangeTick = current.nextWindChangeTick + config.windChangeMinTicks,
            )
        }
        return current
    }

    /**
     * Скорость ветра для [changeNumber]-й смены.
     *
     * Хеш, а не `Random`: одинаковый seed даёт одинаковую последовательность
     * ветров, и реплей совпадает с реальностью.
     */
    fun windAt(config: BomberConfig, seed: Long, changeNumber: Long): Int {
        if (config.windDriftBand.isEmpty()) return 0
        val min = config.windDriftBand.first().min
        val max = config.windDriftBand.last().max
        val span = (max - min + 1).coerceAtLeast(1)
        val key = "${config.seedSalt}|$seed|$changeNumber"
        val h = key.hashCode().toLong() * 2654435761L
        return min + (((h ushr 1) % span).toInt() + span) % span
    }

    /**
     * Куда снесёт снаряд при текущем ветре.
     *
     * Возвращает диапазон сноса по горизонтали: в SR2 ветер сносит
     * на 0–3 сектора в зависимости от скорости.
     */
    fun driftRange(state: BomberState, config: BomberConfig): IntRange =
        config.driftFor(state.windSpeed)
}
