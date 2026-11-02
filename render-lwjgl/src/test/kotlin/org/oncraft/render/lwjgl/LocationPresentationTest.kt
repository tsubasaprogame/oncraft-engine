package org.oncraft.render.lwjgl

import org.junit.jupiter.api.Test
import org.oncraft.render.api.RenderFacility
import org.oncraft.render.api.RenderLanding
import org.oncraft.render.api.RenderLocation
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderShip
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWeapon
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

    @Test
    fun `planet title numbers duplicate facilities by position`() {
        val duplicate = RenderFacility("alpha", "Alpha", "BAR")
        val model = presentation(
            kind = RenderLocationKind.PLANET,
            facilities = listOf(
                duplicate,
                RenderFacility("beta", "Beta", "DOCK"),
                duplicate,
            ),
        )

        assertEquals("PLANET planet — 1: Alpha | 2: Beta | 3: Alpha", model.title)
    }

    @Test
    fun `combat slot pips are presented only in space`() {
        val space = combatPresentationForLocation(combatSnapshot(RenderLocationKind.SPACE))

        assertEquals(listOf(2), space?.slotPips?.map { it.slotIndex })
        assertNull(combatPresentationForLocation(combatSnapshot(RenderLocationKind.PLANET)))
        assertNull(combatPresentationForLocation(combatSnapshot(RenderLocationKind.FACILITY)))
    }

    @Test
    fun `combat destructions are forwarded only in space`() {
        val destruction = ActiveDestruction("npc", RenderPoint(30f, 40f), 0.5f)

        val space = combatPresentationForLocation(
            combatSnapshot(RenderLocationKind.SPACE),
            destructions = listOf(destruction),
        )

        assertEquals(listOf(destruction), space?.destructions)
        assertNull(
            combatPresentationForLocation(
                combatSnapshot(RenderLocationKind.PLANET),
                destructions = listOf(destruction),
            ),
        )
    }

    private fun combatSnapshot(kind: RenderLocationKind) = RenderSnapshot(
        sequence = 1,
        tick = 1,
        systemId = "sol",
        worldPhase = RenderWorldPhase.PLANNING,
        ships = listOf(
            RenderShip(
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
                weapons = listOf(
                    RenderWeapon(
                        slotIndex = 2,
                        moduleId = "laser",
                        damage = 10,
                        range = 100,
                        initiative = 1,
                        damageType = "LASER",
                    ),
                ),
            ),
        ),
        bodies = emptyList(),
        location = RenderLocation(kind = kind),
    )

    private fun presentation(
        tick: Long = 1,
        requestTick: Long? = null,
        kind: RenderLocationKind = RenderLocationKind.SPACE,
        facilityId: String? = null,
        facilities: List<RenderFacility> = listOf(
            RenderFacility("alpha", "Alpha", "BAR"),
            RenderFacility("beta", "Beta", "DOCK"),
            RenderFacility("gamma", "Gamma", "MARKET"),
        ),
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
                facilities = facilities,
                pendingLanding = requestTick?.let { RenderLanding("moon", it) },
            ),
        ),
    )
}
