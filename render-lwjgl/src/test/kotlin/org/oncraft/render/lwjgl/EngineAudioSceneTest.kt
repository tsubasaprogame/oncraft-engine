package org.oncraft.render.lwjgl

import org.oncraft.audio.AudioPosition
import org.oncraft.render.api.RenderLocation
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderShip
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EngineAudioSceneTest {
    private data class Start(val key: String, val soundId: String, val position: AudioPosition)

    private val starts = mutableListOf<Start>()
    private val moves = mutableListOf<Pair<String, AudioPosition>>()
    private val stops = mutableListOf<String>()
    private val scene = EngineAudioScene(
        playLoopAt = { key, soundId, position -> starts += Start(key, soundId, position) },
        setLoopPosition = { key, position -> moves += key to position },
        stopLoopAt = { stops += it },
    )

    @Test
    fun `player has priority and only seven nearest moving npcs start`() {
        val npcs = (1..10).map { index ->
            ship("npc$index", x = index * 10f, speed = 1.0)
        } + ship("stopped", x = 1f, speed = 0.0)

        scene.update(snapshot(npcs + ship("player", player = true, speed = 1.0)))

        assertEquals(8, starts.size)
        assertEquals("ship:sol:player", starts.first().key)
        assertEquals((1..7).map { "ship:sol:npc$it" }, starts.drop(1).map { it.key })
        assertTrue(starts.all { it.soundId == "audio/combat/engine.wav" })
    }

    @Test
    fun `selected ship moves without restart and stale loops stop outside space`() {
        val player = ship("player", player = true, x = 100f, y = 50f, speed = 1.0)
        scene.update(snapshot(listOf(player)))
        scene.update(snapshot(listOf(player.copy(position = RenderPoint(200f, 100f)))))

        assertEquals(1, starts.size)
        assertEquals(AudioPosition(10f, 0f, -5f), starts.single().position)
        assertEquals("ship:sol:player" to AudioPosition(20f, 0f, -10f), moves.single())

        scene.update(snapshot(listOf(player), kind = RenderLocationKind.PLANET))
        assertEquals(listOf("ship:sol:player"), stops)
    }

    @Test
    fun `equidistant npcs use stable id ordering`() {
        scene.update(
            snapshot(
                listOf(
                    ship("npc-b", x = 10f, speed = 1.0),
                    ship("npc-a", x = -10f, speed = 1.0),
                    ship("player", player = true, speed = 1.0),
                ),
            ),
        )

        assertEquals(
            listOf("ship:sol:player", "ship:sol:npc-a", "ship:sol:npc-b"),
            starts.map { it.key },
        )
    }

    private fun snapshot(
        ships: List<RenderShip>,
        kind: RenderLocationKind = RenderLocationKind.SPACE,
    ) = RenderSnapshot(
        sequence = 1,
        tick = 1,
        systemId = "sol",
        worldPhase = RenderWorldPhase.PLANNING,
        ships = ships,
        bodies = emptyList(),
        location = RenderLocation(kind = kind, systemId = "sol"),
    )

    private fun ship(
        id: String,
        player: Boolean = false,
        x: Float = 0f,
        y: Float = 0f,
        speed: Double,
    ) = RenderShip(
        id = id,
        player = player,
        position = RenderPoint(x, y),
        heading = 0.0,
        speed = speed,
        hullHp = 100,
        maxHullHp = 100,
        shieldHp = 0,
        maxShieldHp = 0,
        modelId = "scout",
    )
}
