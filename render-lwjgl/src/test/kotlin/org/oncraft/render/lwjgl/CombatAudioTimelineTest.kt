package org.oncraft.render.lwjgl

import org.oncraft.audio.AudioPosition
import org.oncraft.render.api.RenderCombat
import org.oncraft.render.api.RenderLocation
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderShip
import org.oncraft.render.api.RenderShot
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CombatAudioTimelineTest {
    @Test
    fun `laser hit and one explosion follow visual timing and authoritative positions`() {
        val calls = mutableListOf<Pair<String, AudioPosition>>()
        val timeline = CombatAudioTimeline(tickNanos = 100, playAt = { id, position -> calls += id to position })
        timeline.offer(snapshot(sequence = 1, hullHp = 10), nowNanos = 0)
        timeline.sample(499)
        assertTrue(calls.isEmpty())
        timeline.offer(snapshot(sequence = 2, hullHp = 0, elapsed = 5, shots = listOf(shot())), nowNanos = 500)

        timeline.sample(500)
        assertEquals(listOf("audio/combat/laser.wav" to AudioPosition(1f, 0f, -2f)), calls)

        timeline.sample(1299)
        assertEquals(1, calls.size)
        timeline.sample(1300)
        assertEquals(
            listOf(
                "audio/combat/laser.wav" to AudioPosition(1f, 0f, -2f),
                "audio/combat/hit.wav" to AudioPosition(3f, 0f, -4f),
                "audio/combat/explosion.wav" to AudioPosition(3f, 0f, -4f),
            ),
            calls,
        )

        timeline.offer(snapshot(sequence = 3, hullHp = 0, elapsed = 5, shots = listOf(shot())), nowNanos = 1400)
        timeline.sample(1400)
        assertEquals(3, calls.size)
    }

    @Test
    fun `zero damage has no hit`() {
        val calls = mutableListOf<Pair<String, AudioPosition>>()
        val timeline = CombatAudioTimeline(100) { id, position -> calls += id to position }
        timeline.offer(snapshot(1, hullHp = 10), 0)
        timeline.offer(snapshot(2, hullHp = 10, elapsed = 5, shots = listOf(shot().copy(damage = 0))), 500)

        timeline.sample(1300)

        assertEquals(listOf("audio/combat/laser.wav"), calls.map { it.first })
    }

    @Test
    fun `simultaneous lethal shots produce one explosion`() {
        val calls = mutableListOf<Pair<String, AudioPosition>>()
        val timeline = CombatAudioTimeline(100) { id, position -> calls += id to position }
        timeline.offer(snapshot(1, hullHp = 10), 0)
        timeline.offer(snapshot(2, hullHp = 0, elapsed = 5, shots = listOf(shot(0), shot(1))), 500)

        timeline.sample(1300)

        assertEquals(2, calls.count { it.first == "audio/combat/laser.wav" })
        assertEquals(2, calls.count { it.first == "audio/combat/hit.wav" })
        assertEquals(1, calls.count { it.first == "audio/combat/explosion.wav" })
    }

    @Test
    fun `initially dead target and stale sequence do not invent events`() {
        val calls = mutableListOf<Pair<String, AudioPosition>>()
        val timeline = CombatAudioTimeline(100) { id, position -> calls += id to position }
        timeline.offer(snapshot(2, hullHp = 0), 0)
        timeline.offer(snapshot(1, hullHp = 0, elapsed = 5, shots = listOf(shot())), 500)
        timeline.sample(1300)
        assertTrue(calls.isEmpty())

        timeline.offer(snapshot(3, hullHp = 0, elapsed = 5, shots = listOf(shot())), 1400)
        timeline.sample(2200)
        assertEquals(listOf("audio/combat/laser.wav", "audio/combat/hit.wav"), calls.map { it.first })
    }

    @Test
    fun `leaving space clears pending cues`() {
        val calls = mutableListOf<Pair<String, AudioPosition>>()
        val timeline = CombatAudioTimeline(100) { id, position -> calls += id to position }
        timeline.offer(snapshot(1, hullHp = 10), 0)
        timeline.offer(snapshot(2, hullHp = 0, elapsed = 5, shots = listOf(shot())), 500)
        timeline.offer(snapshot(3, hullHp = 0, kind = RenderLocationKind.PLANET), 600)

        timeline.sample(1300)

        assertTrue(calls.isEmpty())
    }

    private fun shot(volleyIndex: Int = 0) = RenderShot(
        shooterId = "player",
        targetId = "npc",
        from = RenderPoint(10f, 20f),
        to = RenderPoint(30f, 40f),
        damage = 10,
        moduleId = "laser_mk1",
        slotIndex = 0,
        damageType = "LASER",
        volleyIndex = volleyIndex,
        delayTicks = 5,
    )

    private fun snapshot(
        sequence: Long,
        hullHp: Int,
        elapsed: Int = 0,
        shots: List<RenderShot> = emptyList(),
        kind: RenderLocationKind = RenderLocationKind.SPACE,
    ) = RenderSnapshot(
        sequence = sequence,
        tick = sequence,
        systemId = "sol",
        worldPhase = if (shots.isEmpty()) RenderWorldPhase.PLANNING else RenderWorldPhase.RESOLVING,
        ships = listOf(
            RenderShip("npc", false, RenderPoint(30f, 40f), 0.0, 0.0, hullHp, 100, 0, 0, "scout"),
        ),
        bodies = emptyList(),
        combat = RenderCombat(1, 100, 100 - elapsed, null, lastShots = shots),
        location = RenderLocation(kind = kind, systemId = "sol"),
    )
}
