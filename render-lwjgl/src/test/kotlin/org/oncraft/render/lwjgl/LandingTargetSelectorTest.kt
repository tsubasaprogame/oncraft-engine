package org.oncraft.render.lwjgl

import org.junit.jupiter.api.Test
import org.oncraft.render.api.RenderBody
import org.oncraft.render.api.RenderBodyKind
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderShip
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LandingTargetSelectorTest {
    @Test
    fun `nearest moon wins and stations are ignored`() {
        val snapshot = snapshot(
            bodies = listOf(
                body("station", RenderBodyKind.STATION, 1f, 1f),
                body("planet", RenderBodyKind.PLANET, 30f, 40f),
                body("moon", RenderBodyKind.MOON, 6f, 8f),
            ),
        )

        assertEquals("moon", LandingTargetSelector.nearestPlanetOrMoon(snapshot))
    }

    @Test
    fun `nearest planet wins when it is closer than every moon`() {
        val snapshot = snapshot(
            bodies = listOf(
                body("moon", RenderBodyKind.MOON, 30f, 40f),
                body("planet", RenderBodyKind.PLANET, 6f, 8f),
            ),
        )

        assertEquals("planet", LandingTargetSelector.nearestPlanetOrMoon(snapshot))
    }

    @Test
    fun `equal distances use a stable id tie break`() {
        val snapshot = snapshot(
            bodies = listOf(
                body("zeta", RenderBodyKind.PLANET, 3f, 4f),
                body("alpha", RenderBodyKind.MOON, 4f, 3f),
            ),
        )

        assertEquals("alpha", LandingTargetSelector.nearestPlanetOrMoon(snapshot))
    }

    @Test
    fun `missing player or eligible bodies produces no target`() {
        assertNull(LandingTargetSelector.nearestPlanetOrMoon(snapshot(player = null)))
        assertNull(
            LandingTargetSelector.nearestPlanetOrMoon(
                snapshot(bodies = listOf(body("station", RenderBodyKind.STATION, 1f, 1f))),
            ),
        )
    }

    private fun snapshot(
        player: RenderShip? = ship(),
        bodies: List<RenderBody> = emptyList(),
    ) = RenderSnapshot(
        sequence = 1,
        tick = 1,
        systemId = "sol",
        worldPhase = RenderWorldPhase.PLANNING,
        ships = listOfNotNull(player),
        bodies = bodies,
    )

    private fun ship() = RenderShip(
        id = "player",
        player = true,
        position = RenderPoint(0f, 0f),
        heading = 0.0,
        speed = 0.0,
        hullHp = 100,
        maxHullHp = 100,
        shieldHp = 0,
        maxShieldHp = 0,
        modelId = "scout",
    )

    private fun body(id: String, kind: RenderBodyKind, x: Float, y: Float) = RenderBody(
        id = id,
        kind = kind,
        position = RenderPoint(x, y),
        radius = 10f,
        modelId = id,
    )
}
