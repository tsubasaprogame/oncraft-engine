package org.oncraft.render.lwjgl

import org.junit.jupiter.api.Test
import org.oncraft.render.api.RenderFacility
import org.oncraft.render.api.RenderLanding
import org.oncraft.render.api.RenderLocation
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LocationPresentationTest {
    @Test
    fun `landing progress uses only snapshot ticks and clamps at ninety`() {
        val requestTick = 100L

        assertEquals(0, presentation(tick = 100, requestTick = requestTick).landingProgress)
        assertEquals(45, presentation(tick = 145, requestTick = requestTick).landingProgress)
        assertEquals(90, presentation(tick = 190, requestTick = requestTick).landingProgress)
        assertEquals(90, presentation(tick = 500, requestTick = requestTick).landingProgress)
        assertNull(presentation(tick = 500, requestTick = null).landingProgress)
    }

    @Test
    fun `planet pips retain one based facility positions`() {
        val model = presentation(kind = RenderLocationKind.PLANET)

        assertEquals(listOf(1, 2, 3), model.facilityPips.map { it.key })
        assertEquals(listOf("alpha", "beta", "gamma"), model.facilityPips.map { it.facilityId })
        assertEquals(listOf("Alpha", "Beta", "Gamma"), model.facilityPips.map { it.name })
    }

    @Test
    fun `facility pip retains its original sparse position`() {
        val model = presentation(kind = RenderLocationKind.FACILITY, facilityId = "beta")

        assertEquals(2, model.facilityPips.single().key)
        assertEquals("beta", model.facilityPips.single().facilityId)
    }

    @Test
    fun `space has no facility pips`() {
        assertEquals(emptyList(), presentation().facilityPips)
    }

    @Test
    fun `titles expose landing progress planet facilities and facility controls`() {
        assertEquals("SPACE", presentation().title)
        assertEquals("SPACE — Landing 45/90", presentation(tick = 145, requestTick = 100).title)
        assertEquals(
            "PLANET planet — 1: Alpha | 2: Beta | 3: Gamma",
            presentation(kind = RenderLocationKind.PLANET).title,
        )
        assertEquals(
            "FACILITY Beta — Esc: leave | T: takeoff",
            presentation(kind = RenderLocationKind.FACILITY, facilityId = "beta").title,
        )
    }

    private fun presentation(
        tick: Long = 1,
        requestTick: Long? = null,
        kind: RenderLocationKind = RenderLocationKind.SPACE,
        facilityId: String? = null,
    ) = LocationPresentation(
        RenderSnapshot(
            sequence = 1,
            tick = tick,
            systemId = "sol",
            worldPhase = RenderWorldPhase.PLANNING,
            ships = emptyList(),
            bodies = emptyList(),
            location = RenderLocation(
                kind = kind,
                systemId = "sol",
                planetId = if (kind == RenderLocationKind.SPACE) null else "planet",
                facilityId = facilityId,
                facilities = listOf(
                    RenderFacility("alpha", "Alpha", "BAR"),
                    RenderFacility("beta", "Beta", "DOCK"),
                    RenderFacility("gamma", "Gamma", "MARKET"),
                ),
                pendingLanding = requestTick?.let { RenderLanding("moon", it) },
            ),
        ),
    )
}
