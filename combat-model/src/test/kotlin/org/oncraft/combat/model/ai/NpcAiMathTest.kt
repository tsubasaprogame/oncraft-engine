package org.oncraft.combat.model.ai

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.oncraft.entity.model.Coordinates
import kotlin.random.Random

/**
 * TD-81 (Landing Zone): тесты зоны посадки и точки вылета.
 */
class NpcAiMathTest {

    @Test
    fun `takeoff spawn is at landing zone radius from hangar`() {
        val hangar = Coordinates(1000, 1000)
        val spawn = NpcAiMath.takeoffSpawn(hangar, Random(42))
        val d = NpcAiMath.distance(
            hangar.x.toFloat(), hangar.y.toFloat(),
            spawn.x.toFloat(), spawn.y.toFloat()
        )
        // Радиус зоны с точностью до int-усечения.
        assertTrue(
            d in (NpcAiMath.LANDING_ZONE_RADIUS - 5.0)..(NpcAiMath.LANDING_ZONE_RADIUS + 5.0),
            "Takeoff spawn must be at zone radius, got d=$d"
        )
    }

    @Test
    fun `landing zone radius is 150`() {
        assertEquals(150.0, NpcAiMath.LANDING_ZONE_RADIUS)
    }
}
