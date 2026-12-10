package org.oncraft.render.lwjgl

import org.junit.jupiter.api.Test
import org.oncraft.render.api.RenderLocation
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderShip
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CombatDestructionTimelineTest {
    @Test
    fun `hull transition creates one bounded effect at authoritative position`() {
        val timeline = CombatDestructionTimeline()
        timeline.offer(snapshot(sequence = 1, hullHp = 20), 0)
        timeline.offer(snapshot(sequence = 2, hullHp = 0, x = 30f, y = 40f), 100)
        timeline.offer(snapshot(sequence = 3, hullHp = 0, x = 30f, y = 40f), 200)

        val active = timeline.sample(300).single()
        assertEquals("npc", active.shipId)
        assertEquals(RenderPoint(30f, 40f), active.position)
        assertEquals(200f / 600_000_000f, active.progress)
        assertTrue(timeline.sample(600_000_101L).isEmpty())
    }

    @Test
    fun `initially dead ship and old snapshots do not create effects`() {
        val timeline = CombatDestructionTimeline()
        timeline.offer(snapshot(sequence = 2, hullHp = 0), 0)
        timeline.offer(snapshot(sequence = 1, hullHp = 20), 100)

        assertTrue(timeline.sample(200).isEmpty())
    }

    @Test
    fun `system change and leaving space clear effects`() {
        val timeline = CombatDestructionTimeline()
        timeline.offer(snapshot(sequence = 1, hullHp = 20), 0)
        timeline.offer(snapshot(sequence = 2, hullHp = 0), 100)
        assertEquals(1, timeline.sample(200).size)

        timeline.offer(snapshot(sequence = 3, systemId = "other", hullHp = 0), 300)
        assertTrue(timeline.sample(400).isEmpty())

        timeline.offer(snapshot(sequence = 4, hullHp = 20), 500)
        timeline.offer(snapshot(sequence = 5, hullHp = 0, location = RenderLocationKind.PLANET), 600)
        assertTrue(timeline.sample(700).isEmpty())
    }

    private fun snapshot(
        sequence: Long,
        systemId: String = "sol",
        hullHp: Int,
        x: Float = 0f,
        y: Float = 0f,
        location: RenderLocationKind = RenderLocationKind.SPACE,
    ) = RenderSnapshot(
        sequence = sequence,
        tick = sequence,
        systemId = systemId,
        worldPhase = RenderWorldPhase.PLANNING,
        ships = listOf(ship(hullHp, x, y)),
        bodies = emptyList(),
        location = RenderLocation(kind = location, systemId = systemId),
    )

    private fun ship(hullHp: Int, x: Float, y: Float) = RenderShip(
        id = "npc",
        player = false,
        position = RenderPoint(x, y),
        heading = 0.0,
        speed = 0.0,
        hullHp = hullHp,
        maxHullHp = 100,
        shieldHp = 0,
        maxShieldHp = 0,
        modelId = "scout",
    )
}
