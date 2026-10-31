package org.oncraft.render.lwjgl

import org.oncraft.audio.AudioPosition
import org.oncraft.render.api.RenderLocation
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderShip
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpatialAudioListenerTest {
    private data class Call(
        val position: AudioPosition,
        val forward: AudioPosition,
        val up: AudioPosition,
    )

    @Test
    fun `uses authoritative player position and zero heading`() {
        val calls = mutableListOf<Call>()
        val listener = SpatialAudioListener { position, forward, up ->
            calls += Call(position, forward, up)
        }

        listener.update(snapshot(player = player(x = 100f, y = 50f, heading = 0.0)))

        assertEquals(
            Call(
                position = AudioPosition(10f, 0f, -5f),
                forward = AudioPosition(1f, 0f, 0f),
                up = AudioPosition(0f, 1f, 0f),
            ),
            calls.single(),
        )
    }

    @Test
    fun `maps half pi heading into the scene plane`() {
        val calls = mutableListOf<Call>()
        val listener = SpatialAudioListener { position, forward, up ->
            calls += Call(position, forward, up)
        }

        listener.update(snapshot(player = player(heading = PI / 2)))

        val forward = calls.single().forward
        assertEquals(0f, forward.x, 0.0001f)
        assertEquals(0f, forward.y, 0.0001f)
        assertEquals(-1f, forward.z, 0.0001f)
    }

    @Test
    fun `ignores snapshots without the player ship`() {
        val calls = mutableListOf<Call>()
        val listener = SpatialAudioListener { position, forward, up ->
            calls += Call(position, forward, up)
        }

        listener.update(snapshot(player = player().copy(player = false)))

        assertTrue(calls.isEmpty())
    }

    @Test
    fun `ignores planet and facility locations`() {
        val calls = mutableListOf<Call>()
        val listener = SpatialAudioListener { position, forward, up ->
            calls += Call(position, forward, up)
        }

        listener.update(snapshot(kind = RenderLocationKind.PLANET))
        listener.update(snapshot(kind = RenderLocationKind.FACILITY))

        assertTrue(calls.isEmpty())
    }

    private fun snapshot(
        kind: RenderLocationKind = RenderLocationKind.SPACE,
        player: RenderShip = player(),
    ) = RenderSnapshot(
        sequence = 1,
        tick = 1,
        systemId = "sol",
        worldPhase = RenderWorldPhase.PLANNING,
        ships = listOf(player),
        bodies = emptyList(),
        location = RenderLocation(kind = kind, systemId = "sol"),
    )

    private fun player(
        x: Float = 0f,
        y: Float = 0f,
        heading: Double = 0.0,
    ) = RenderShip(
        id = "player",
        player = true,
        position = RenderPoint(x, y),
        heading = heading,
        speed = 0.0,
        hullHp = 100,
        maxHullHp = 100,
        shieldHp = 0,
        maxShieldHp = 0,
        modelId = "scout",
    )
}
