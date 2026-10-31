package org.oncraft.render.lwjgl

import org.junit.jupiter.api.Test
import org.oncraft.render.api.RenderCombat
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderShot
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VolleyTimelineTest {
    @Test
    fun `shots become due from authoritative elapsed ticks and age has an inter-snapshot fraction`() {
        val timeline = VolleyTimeline(tickNanos = 100)
        timeline.offer(snapshot(sequence = 1, elapsed = 10, shots = listOf(shot(20), shot(5))), nowNanos = 1_000)

        val halfway = timeline.sample(1_050)

        assertEquals(listOf(5), halfway.map { it.shot.delayTicks })
        assertEquals(5.5f, halfway.single().ageTicks, 0.0001f)

        timeline.offer(snapshot(sequence = 2, elapsed = 20, shots = listOf(shot(20), shot(5))), nowNanos = 1_100)
        val due = timeline.sample(1_100)
        assertEquals(listOf(5, 20), due.map { it.shot.delayTicks })
        assertEquals(listOf(15f, 0f), due.map { it.ageTicks })
    }

    @Test
    fun `a later snapshot and an exact repeat do not restart the same turn`() {
        val timeline = VolleyTimeline(tickNanos = 100)
        val first = snapshot(sequence = 1, elapsed = 10, shots = listOf(shot(10)))
        timeline.offer(first, nowNanos = 0)
        assertEquals(0.5f, timeline.sample(50).single().ageTicks, 0.0001f)

        val next = snapshot(sequence = 2, elapsed = 11, shots = listOf(shot(10)))
        timeline.offer(next, nowNanos = 100)
        assertEquals(1.5f, timeline.sample(150).single().ageTicks, 0.0001f)

        timeline.offer(next, nowNanos = 200)
        assertEquals(2f, timeline.sample(250).single().ageTicks, 0.0001f)
    }

    @Test
    fun `new sequence with unchanged volley timing preserves active shot age`() {
        val timeline = VolleyTimeline(tickNanos = 100)
        val first = snapshot(sequence = 1, turn = 4, elapsed = 10, shots = listOf(shot(10)))
        timeline.offer(first, nowNanos = 0)
        assertEquals(0.5f, timeline.sample(50).single().ageTicks, 0.0001f)

        timeline.offer(first.copy(sequence = 2, tick = 2), nowNanos = 100)

        assertEquals(1f, timeline.sample(100).single().ageTicks, 0.0001f)
    }

    @Test
    fun `new turn starts a new volley even when the shot is identical`() {
        val timeline = VolleyTimeline(tickNanos = 100)
        timeline.offer(snapshot(sequence = 1, turn = 1, elapsed = 80, shots = listOf(shot(0))), nowNanos = 0)
        assertEquals(80f, timeline.sample(0).single().ageTicks)

        timeline.offer(snapshot(sequence = 2, turn = 2, elapsed = 0, shots = listOf(shot(0))), nowNanos = 100)

        assertEquals(0f, timeline.sample(100).single().ageTicks)
    }

    @Test
    fun `late snapshot uses elapsed ticks instead of replaying the turn from zero`() {
        val timeline = VolleyTimeline(tickNanos = 100)

        timeline.offer(snapshot(sequence = 8, elapsed = 40, shots = listOf(shot(30))), nowNanos = 500)

        assertEquals(10f, timeline.sample(500).single().ageTicks)
    }

    @Test
    fun `system switch clears the previous volley`() {
        val timeline = VolleyTimeline(tickNanos = 100)
        timeline.offer(snapshot(systemId = "sol", sequence = 5, elapsed = 40, shots = listOf(shot(0))), nowNanos = 0)
        assertEquals(1, timeline.sample(0).size)

        timeline.offer(snapshot(systemId = "alpha", sequence = 1, combat = null), nowNanos = 100)

        assertTrue(timeline.sample(200).isEmpty())
    }

    @Test
    fun `leaving combat clears the current volley`() {
        val timeline = VolleyTimeline(tickNanos = 100)
        timeline.offer(snapshot(sequence = 1, elapsed = 40, shots = listOf(shot(0))), nowNanos = 0)

        timeline.offer(snapshot(sequence = 2, combat = null), nowNanos = 100)

        assertTrue(timeline.sample(100).isEmpty())
    }

    @Test
    fun `local fraction alone cannot make a future shot due`() {
        val timeline = VolleyTimeline(tickNanos = 100)
        timeline.offer(snapshot(sequence = 1, elapsed = 0, shots = listOf(shot(1))), nowNanos = 0)

        assertTrue(timeline.sample(99).isEmpty())

        timeline.offer(snapshot(sequence = 2, elapsed = 1, shots = listOf(shot(1))), nowNanos = 100)
        assertEquals(0f, timeline.sample(100).single().ageTicks)
    }

    @Test
    fun `empty timeline has no active shots`() {
        assertTrue(VolleyTimeline().sample(0).isEmpty())
    }

    private fun snapshot(
        systemId: String = "sol",
        sequence: Long,
        turn: Int = 1,
        elapsed: Int = 0,
        shots: List<RenderShot> = emptyList(),
        combat: RenderCombat? = combat(turn, elapsed, shots),
    ) = RenderSnapshot(
        sequence = sequence,
        tick = sequence,
        systemId = systemId,
        worldPhase = if (combat == null) RenderWorldPhase.PLANNING else RenderWorldPhase.RESOLVING,
        ships = emptyList(),
        bodies = emptyList(),
        combat = combat,
    )

    private fun combat(turn: Int, elapsed: Int, shots: List<RenderShot>) = RenderCombat(
        turnNumber = turn,
        resolutionTicksTotal = 100,
        tickRemaining = 100 - elapsed,
        sharedTargetId = null,
        lastShots = shots,
    )

    private fun shot(delayTicks: Int) = RenderShot(
        shooterId = "player",
        targetId = "npc",
        from = RenderPoint(0f, 0f),
        to = RenderPoint(10f, 0f),
        damage = 10,
        moduleId = "laser_mk1",
        slotIndex = 2,
        damageType = "LASER",
        volleyIndex = delayTicks,
        delayTicks = delayTicks,
    )
}
