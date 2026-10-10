package org.oncraft.combat.model.ai

import org.oncraft.combat.model.NpcBehavior
import org.oncraft.system.state.ShipInSpace
import kotlin.math.sqrt

/**
 * TD-81: общие хелперы для considerations (устранение дублирования).
 */
object NpcAiMath {

    /** Margin для порога посадки (как было в decideTrader). */
    const val LANDING_TRIGGER_MARGIN: Double = 10.0

    /** Минимальный порог посадки. */
    const val LANDING_TRIGGER_MIN: Double = 50.0

    /**
     * Порог дистанции, при котором NPC триггерит посадку (DockAt).
     * Путь за HANGAR_LANDING_TICKS + margin, не меньше LANDING_TRIGGER_MIN.
     * Используется и в TradeConsideration, и в FleeConsideration.
     */
    fun landingTriggerDist(ship: ShipInSpace): Double {
        val speed = ship.velocity.magnitude.coerceAtLeast(0.1)
        return (speed * NpcBehavior.HANGAR_LANDING_TICKS + LANDING_TRIGGER_MARGIN)
            .coerceAtLeast(LANDING_TRIGGER_MIN)
    }

    /** Дистанция между двумя точками. */
    fun distance(x1: Float, y1: Float, x2: Float, y2: Float): Double {
        val dx = (x2 - x1).toDouble()
        val dy = (y2 - y1).toDouble()
        return sqrt(dx * dx + dy * dy)
    }
}
