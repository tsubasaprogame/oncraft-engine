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
        // TAKEOFF_SPAWN_RADIUS = LANDING_ZONE_RADIUS * 1.5 = 120.0
        val expected = NpcAiMath.TAKEOFF_SPAWN_RADIUS
        assertTrue(
            d in (expected - 5.0)..(expected + 5.0),
            "Takeoff spawn must be at TAKEOFF_SPAWN_RADIUS ($expected), got d=$d"
        )
    }

    @Test
    fun `landing zone radius is 50`() {
        // TD-85: уменьшено с 80 до 50 — при freeze корабль ближе к планете.
        assertEquals(50.0, NpcAiMath.LANDING_ZONE_RADIUS)
    }

    @Test
    fun `hostile threshold is the TD-80 diagnostic baseline`() {
        assertEquals(-25, NpcAiMath.HOSTILE_THRESHOLD)
    }
}
