package org.oncraft.combat.model

import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.SystemState
import org.oncraft.world.model.NpcGoal

/**
 * Конвертирует NpcGoal в waypoint координаты для NPC pathfinding.
 * Чистая функция, детерминированная (no RNG).
 * TD-78 Step 4.
 */
object NpcNavigator {
    /**
     * Вычисляет waypoint для заданной цели.
     *
     * @param goal Цель NPC (TravelTo, Patrol, etc.)
     * @param currentPosition Текущая позиция NPC (Int coordinates)
     * @param systemState Runtime состояние системы (ships, combat)
     * @param systemMap Статическая карта системы (planets, facilities)
     * @param tick Текущий тик (для orbital motion)
     * @return Waypoint координаты или null если цель недостижима
     */
    fun waypointFor(
        goal: NpcGoal,
        currentPosition: Coordinates,
        systemState: SystemState,
        systemMap: StarSystem,
        tick: Long
    ): Coordinates? = when (goal) {
        is NpcGoal.Idle -> null  // стоит на месте
        is NpcGoal.TravelTo -> waypointToObject(goal.objectId, systemMap, tick)
        is NpcGoal.Patrol -> waypointPatrol(goal.waypoints, currentPosition)
        is NpcGoal.FleeFrom -> waypointFlee(goal.shipId, currentPosition, systemState)
        is NpcGoal.DockAt -> waypointToObject(goal.stationId, systemMap, tick)
        is NpcGoal.Escort -> waypointEscort(goal.shipId, currentPosition, systemState)
        // TD-79a: WaitAt = «стоять на месте», НЕ «лететь к объекту».
        // Раньше возвращались координаты объекта → NPC продолжал движение
        // к планете/станции и «втыкался» в цель (симптом «упёрся в планету»).
        is NpcGoal.WaitAt -> null
    }

    /**
     * Waypoint к объекту (планете, станции, facility).
     * Использует orbital motion для планет.
     */
    private fun waypointToObject(
        objectId: String,
        systemMap: StarSystem,
        tick: Long
    ): Coordinates? {
        // 1. Find planet by ID
        val planet = systemMap.planets.find { it.id == objectId }
        if (planet != null) {
            val (fx, fy) = planet.positionAtFloat(tick)
            return Coordinates(fx.toInt(), fy.toInt())
        }

        // 2. Find facility by ID (facilities are on planets, use planet position)
        // Iterate through all planets, check planet.facilities
        for (p in systemMap.planets) {
            val facility = p.facilities.find { it.id == objectId }
            if (facility != null) {
                val (fx, fy) = p.positionAtFloat(tick)
                return Coordinates(fx.toInt(), fy.toInt())
            }
        }

        // 3. Find station by ID
        val station = systemMap.stations.find { it.stationId == objectId }
        if (station != null) {
            val (fx, fy) = station.positionAtFloat(tick)
            return Coordinates(fx.toInt(), fy.toInt())
        }

        // 4. Object not found
        return null
    }

    /**
     * Waypoint для патруля — циклический обход точек.
     * Возвращает ближайшую waypoint, которая не достигнута.
     */
    private fun waypointPatrol(
        waypoints: List<Coordinates>,
        currentPosition: Coordinates
    ): Coordinates? {
        if (waypoints.isEmpty()) return null

        // Найти ближайшую точку патруля
        // Простая эвристика: первая точка, до которой расстояние > 10
        val threshold = 10
        val target = waypoints.firstOrNull { wp ->
            distance(currentPosition, wp) > threshold
        }

        // Если все точки достигнуты, вернуть первую (циклический патруль)
        return target ?: waypoints.first()
    }

    /**
     * Waypoint для побега — противоположное направление от угрозы.
     */
    private fun waypointFlee(
        threatShipId: String,
        currentPosition: Coordinates,
        systemState: SystemState
    ): Coordinates? {
        val threatShip = systemState.findShip(threatShipId) ?: return null
        val (tx, ty) = threatShip.positionFloat

        // Направление от угрозы
        val dx = currentPosition.x - tx.toInt()
        val dy = currentPosition.y - ty.toInt()

        // Waypoint на расстоянии 500 единиц в противоположном направлении
        val fleeDistance = 500
        val magnitude = kotlin.math.sqrt((dx * dx + dy * dy).toDouble())
        if (magnitude < 1.0) return currentPosition  // уже далеко

        val nx = (dx / magnitude * fleeDistance).toInt()
        val ny = (dy / magnitude * fleeDistance).toInt()

        return Coordinates(currentPosition.x + nx, currentPosition.y + ny)
    }

    /**
     * Waypoint для эскорта — следовать за кораблём на дистанции.
     */
    private fun waypointEscort(
        targetShipId: String,
        currentPosition: Coordinates,
        systemState: SystemState
    ): Coordinates? {
        val targetShip = systemState.findShip(targetShipId) ?: return null
        val (tx, ty) = targetShip.positionFloat

        // Простая эвристика: лететь к текущей позиции цели
        // (более сложная логика — предсказание траектории — в будущем)
        return Coordinates(tx.toInt(), ty.toInt())
    }

    private fun distance(a: Coordinates, b: Coordinates): Double {
        val dx = (a.x - b.x).toDouble()
        val dy = (a.y - b.y).toDouble()
        return kotlin.math.sqrt(dx * dx + dy * dy)
    }
}
