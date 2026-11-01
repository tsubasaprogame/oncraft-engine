package org.oncraft.combat.model.ai

import org.oncraft.system.state.ShipInSpace
import kotlin.math.sqrt

/**
 * TD-81: общие хелперы для considerations (устранение дублирования).
 */
object NpcAiMath {

    /**
     * TD-81 (Landing Zone): радиус зоны посадки вокруг цели (КР2-стиль).
     * Корабль «растворяется» в этой зоне, не долетая до точных координат цели.
     * TD-85: уменьшен с 80 до 50 — при freeze корабль ближе к планете, визуально меньше дрейфа.
     */
    const val LANDING_ZONE_RADIUS: Double = 50.0

    /**
     * Радиус, в котором посадка **завершается** (корабль убирается в ангар).
     *
     * Отдельно от [LANDING_ZONE_RADIUS] не случайно: `DockAt` срабатывает
     * на входе в зону, а между `DockAt` и `Landing` корабль продолжает лететь
     * и цель едет по орбите — к моменту проверки расстояние может вырасти.
     *
     * **Запас равен [LANDING_ZONE_RADIUS]: 50 → 100.** Раньше было `* 1.5 = 75`,
     * но при заморозке корабля на краю зоны (49 units) и орбите с шагом
     * ~5 units/тик за 10 тиков посадки он выходил за 75 — и посадка
     * откатывалась в `TravelTo`. Теперь запас вдвое больше триггера:
     * если NPC вообще начал садиться, он сядет.
     */
    const val LANDING_COMPLETE_RADIUS: Double = LANDING_ZONE_RADIUS * 2.0

    /** TD-85: спавн при вылете — рядом с ангаром (15 units), не в пустоте.
     * Раньше TAKEOFF_SPAWN_RADIUS = LANDING_ZONE_RADIUS * 1.5 = 75 — NPC появлялись в "пустоте". */
    const val TAKEOFF_SPAWN_RADIUS: Double = 15.0

    /**
     * TD-80: единый diagnostic baseline враждебной репутации.
     * Пока не влияет на score или выбор цели; это будет сделано в Фазе 3.
     */
    internal const val HOSTILE_THRESHOLD: Int = -25

    /**
     * TD-80/3c: порог дружественной репутации.
     * Если мнение > этого порога — не атакуем (друг).
     */
    const val NEUTRAL_THRESHOLD: Int = 10

    /** Дистанция между двумя точками. */
    fun distance(x1: Float, y1: Float, x2: Float, y2: Float): Double {
        val dx = (x2 - x1).toDouble()
        val dy = (y2 - y1).toDouble()
        return sqrt(dx * dx + dy * dy)
    }

    /**
     * TD-81 (Landing Zone): точка появления корабля при вылете —
     * на границе зоны вокруг объекта-ангара (случайное направление, seeded RNG).
     */
    fun takeoffSpawn(
        hangarPos: org.oncraft.entity.model.Coordinates,
        rng: kotlin.random.Random
    ): org.oncraft.entity.model.Coordinates {
        val angle = rng.nextDouble(0.0, 2 * Math.PI)
        val x = hangarPos.x + (TAKEOFF_SPAWN_RADIUS * kotlin.math.cos(angle)).toInt()
        val y = hangarPos.y + (TAKEOFF_SPAWN_RADIUS * kotlin.math.sin(angle)).toInt()
        return org.oncraft.entity.model.Coordinates(x, y)
    }
}
