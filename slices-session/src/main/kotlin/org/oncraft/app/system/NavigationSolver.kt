package org.oncraft.app.system

import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.GridNavigator
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ShipInSpace
import kotlin.random.Random

/**
 * Разрешение целей и упреждение траектории.
 *
 * ## Почему вынесено
 *
 * Пять функций работали только с картой системы и тиком: ни состояния
 * сессии, ни боя, ни игрока они не читают. Держать их в классе на 1500
 * строк значило мешать навигацию с боем, хотя общего у них — только карта.
 *
 * ## Что здесь важно сохранить
 *
 * **Детерминизм.** [rngFor] выводит сид из `systemId + tick + instanceId`,
 * а не из часов. Порядок вызовов не влияет на результат: каждый корабль
 * получает свою последовательность от своего id.
 *
 * **Точность.** `resolve` и `resolveFloat` дублируются намеренно: интерполяция
 * требует float-путь, а логика боя работает в `Coordinates`. Смешивать их
 * значит терять точность там, где она нужна, и наоборот.
 *
 * @param system карта системы; в сессии не меняется
 * @param tick текущий тик; для позиций на орбите
 */
class NavigationSolver(
    private val system: StarSystem,
    private val tick: () -> Long,
) {

    /** Детерминированный RNG для NPC: сид от системы, тика и корабля. */
    fun rngFor(instanceId: String): Random =
        Random(system.id.hashCode().toLong() + tick() + instanceId.hashCode())

    /**
     * Цели вылета из ангара — объекты, у которых есть ангар.
     *
     * Один источник правды с пулом полёта `NpcBehavior.tradeTargets`:
     * иначе два списка разойдутся, и NPC полетит не туда.
     */
    fun tradeTargetIds(): List<String> = system.hangarObjectIds()

    /** Позиция планеты, луны, станции или прыжкового узла на тике [at]. */
    fun resolve(targetId: String, at: Long = tick()): Coordinates? {
        system.findPlanet(targetId)?.let { return it.positionAt(at) }
        system.planets.forEach { planet ->
            planet.findMoon(targetId)?.let { moon ->
                return planet.positionOfMoon(moon, at)
            }
        }
        system.findStation(targetId)?.let { return it.positionAt(at) }
        system.jumpPoints.find { it.targetSystemId == targetId || it.id == targetId }
            ?.let { return it.coordinates }
        return null
    }

    /** Та же цель, но в float-пути: для интерполяции без округления. */
    fun resolveFloat(targetId: String, at: Long = tick()): Pair<Float, Float>? {
        system.findPlanet(targetId)?.let { return it.positionAtFloat(at) }
        system.planets.forEach { planet ->
            planet.findMoon(targetId)?.let { moon ->
                return planet.positionOfMoonFloat(moon, at)
            }
        }
        system.findStation(targetId)?.let { return it.positionAtFloat(at) }
        system.jumpPoints.find { it.targetSystemId == targetId || it.id == targetId }
            ?.let { return Pair(it.coordinates.x.toFloat(), it.coordinates.y.toFloat()) }
        return null
    }

    /**
     * Упреждение траектории движущейся цели.
     *
     * Итеративно: к моменту прибытия цель окажется в другой точке.
     * `dist / speed` даёт время в тиках, точка уточняется четыре раза —
     * этого хватает для сходимости на орбитальных скоростях.
     */
    fun lead(ship: ShipInSpace, targetId: String): Coordinates? {
        var targetPos = resolve(targetId) ?: return null
        val speed = ship.velocity.magnitude.coerceAtLeast(0.5)
        repeat(4) {
            val dist = GridNavigator.distance(ship.coordinates, targetPos)
            val ticksToHit = (dist / speed).toLong()
            val next = resolve(targetId, tick() + ticksToHit) ?: return targetPos
            targetPos = next
        }
        return targetPos
    }

    /** Float-версия упреждения: тот же расчёт без промежуточного округления. */
    fun leadFloat(
        shipPosition: Pair<Float, Float>,
        shipSpeed: Double,
        targetId: String,
    ): Pair<Float, Float>? {
        var targetPos = resolveFloat(targetId) ?: return null
        val speed = shipSpeed.coerceAtLeast(0.5)
        repeat(4) {
            val dx = (targetPos.first - shipPosition.first).toDouble()
            val dy = (targetPos.second - shipPosition.second).toDouble()
            val dist = kotlin.math.sqrt(dx * dx + dy * dy)
            val ticksToHit = (dist / speed).toLong()
            val next = resolveFloat(targetId, tick() + ticksToHit) ?: return targetPos
            targetPos = next
        }
        return targetPos
    }
}
