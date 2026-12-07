package org.oncraft.combat.model

import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.SystemState
import org.oncraft.world.model.NpcGoal
import kotlin.math.sqrt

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
        // TD-81 (Фикс Landing Bug): FleeFrom с targetObjectId → летим к цели побега
        is NpcGoal.FleeFrom -> {
            val targetObjectId = goal.targetObjectId
            if (targetObjectId != null) {
                waypointToObject(targetObjectId, systemMap, tick)
            } else {
                // Fallback: старое поведение — противоположное от угрозы
                waypointFlee(goal.shipId, currentPosition, systemState, systemMap, tick)
            }
        }
        is NpcGoal.DockAt -> waypointToObject(goal.stationId, systemMap, tick)
        is NpcGoal.Escort -> waypointEscort(goal.shipId, currentPosition, systemState)
        // TD-79a (Вариант B): WaitAt для СТАТИЧНОЙ цели (станция) = стоять на месте.
        // Для ДВИЖУЩЕЙСЯ цели (луна) = следуем за ней.
        // Фикс A (анти-дрожание): позицию follow-цели квантуем на сетку 5 тиков,
        // чтобы waypoint не пересчитывался каждый тик и корабль не подруливал дрожа.
        is NpcGoal.WaitAt ->
            if (isStaticTarget(goal.objectId, systemMap)) null
            else waypointToObject(goal.objectId, systemMap, quantizeFollowTick(tick))
        // TD-81 (Landing Zone): во время Landing автопилот ВЫКЛЮЧЕН — корабль
        // растворяется в зоне (SystemSession обнуляет velocity).
        is NpcGoal.Landing -> null
        // NPC в ангаре/вылетает — ShipInSpace ещё нет или он стоит.
        is NpcGoal.WaitInHangar -> null
        is NpcGoal.Takeoff -> null
        // TD-78 Step 6: погоня за кораблём — waypoint в его текущую позицию.
        is NpcGoal.Pursue -> systemState.findShip(goal.shipId)?.let { target ->
            val (tx, ty) = target.positionFloat
            Coordinates(tx.toInt(), ty.toInt())
        }
        // TD-81 (Фикс 1): побег через jump point — летим к его координатам.
        is NpcGoal.JumpTo -> systemMap.jumpPoints
            .find { it.id == goal.jumpPointId }
            ?.coordinates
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

        // 2. Find moon by ID (TD-79a: moons are valid trade destinations).
        // Moons move around their parent planet → absolute position via positionOfMoonFloat.
        for (p in systemMap.planets) {
            val moon = p.moons.find { it.id == objectId }
            if (moon != null) {
                val (fx, fy) = p.positionOfMoonFloat(moon, tick)
                return Coordinates(fx.toInt(), fy.toInt())
            }
        }

        // 3. Find facility by ID (facilities are on planets, use planet position)
        // Iterate through all planets, check planet.facilities
        for (p in systemMap.planets) {
            val facility = p.facilities.find { it.id == objectId }
            if (facility != null) {
                val (fx, fy) = p.positionAtFloat(tick)
                return Coordinates(fx.toInt(), fy.toInt())
            }
        }

        // 4. Find station by ID
        val station = systemMap.stations.find { it.stationId == objectId }
        if (station != null) {
            val (fx, fy) = station.positionAtFloat(tick)
            return Coordinates(fx.toInt(), fy.toInt())
        }

        // 5. Object not found
        return null
    }

    /**
     * TD-79a: статична ли цель. Станции статичны, всё остальное (планеты, луны) движется.
     */
    fun isStaticTarget(objectId: String, systemMap: StarSystem): Boolean =
        systemMap.stations.any { it.stationId == objectId }

    /**
     * TD-79a фикс A (анти-дрожание): квантование tick для follow-целей.
     * Позиция движущейся цели меняется медленно (int-сдвиг ~раз в 10 тиков),
     * но пересчёт waypoint каждый тик заставляет корабль подруливать дрожью.
     * Квантуем на сетку [FOLLOW_TICK_GRID] тиков — waypoint стабилен между пересчётами.
     */
    private const val FOLLOW_TICK_GRID = 5L

    private fun quantizeFollowTick(tick: Long): Long =
        (tick / FOLLOW_TICK_GRID) * FOLLOW_TICK_GRID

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
     * Waypoint для побега (TD-78 Step 6, фикс 4):
     * целью побега является БЛИЖАЙШИЙ объект с ангаром (станция/планета/луна),
     * чтобы торговец мог укрыться (долетит → DockAt → InHangar → пират не достанет).
     *
     * Если ангаров рядом нет — fallback: лететь от угрозы,
     * но НЕ выходя за границы карты (фикс 3).
     */
    private fun waypointFlee(
        threatShipId: String,
        currentPosition: Coordinates,
        systemState: SystemState,
        systemMap: StarSystem,
        tick: Long
    ): Coordinates? {
        // 1. Ближайший ангар — основная цель побега.
        val nearestHangar = systemMap.hangarObjectIds()
            .mapNotNull { id -> systemMap.positionOf(id, tick)?.let { id to it } }
            .minByOrNull { (_, pos) -> distance(currentPosition, pos) }
        if (nearestHangar != null) {
            return nearestHangar.second
        }

        // 2. Fallback: направление от угрозы, ограниченное границами карты.
        val threatShip = systemState.findShip(threatShipId) ?: return null
        val (tx, ty) = threatShip.positionFloat

        val dx = currentPosition.x - tx.toInt()
        val dy = currentPosition.y - ty.toInt()

        val magnitude = sqrt((dx * dx + dy * dy).toDouble())
        if (magnitude < 1.0) return clampToMap(currentPosition.x + 500, currentPosition.y, systemMap)

        val fleeDistance = 500.0
        val nx = (dx / magnitude * fleeDistance).toInt()
        val ny = (dy / magnitude * fleeDistance).toInt()
        return clampToMap(currentPosition.x + nx, currentPosition.y + ny, systemMap)
    }

    /** Ограничить координаты границами карты (фикс 3: не улетать за карту). */
    private fun clampToMap(x: Int, y: Int, systemMap: StarSystem): Coordinates =
        Coordinates(
            x.coerceIn(0, systemMap.width),
            y.coerceIn(0, systemMap.height)
        )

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
