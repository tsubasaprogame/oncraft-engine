package org.oncraft.render.lwjgl

import org.oncraft.audio.AudioPosition
import org.oncraft.render.api.RenderLocation
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.render.api.RenderModuleState
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderShip
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWorldPhase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ModuleBreakAudioSceneTest {
    @Test
    fun `healthy to broken plays once at authoritative ship position`() {
        val calls = mutableListOf<Pair<String, AudioPosition>>()
        val scene = ModuleBreakAudioScene { id, position -> calls += id to position }
        scene.update(snapshot(sequence = 1, broken = false, enabled = false))
        assertTrue(calls.isEmpty())

        scene.update(snapshot(sequence = 2, broken = true, enabled = false))
        scene.update(snapshot(sequence = 3, broken = true, enabled = false))

        assertEquals(
            listOf("audio/combat/module_break.wav" to AudioPosition(3f, 0f, -4f)),
            calls,
        )
    }

    @Test
    fun `initially broken stale sequence and replacement do not invent a break`() {
        val calls = mutableListOf<Pair<String, AudioPosition>>()
        val scene = ModuleBreakAudioScene { id, position -> calls += id to position }
        scene.update(snapshot(sequence = 2, broken = true))
        scene.update(snapshot(sequence = 1, broken = false))

        scene.update(snapshot(sequence = 3, broken = true, moduleId = "shield_mk2"))

        assertTrue(calls.isEmpty())
    }

    @Test
    fun `repaired module can break again`() {
        val calls = mutableListOf<Pair<String, AudioPosition>>()
        val scene = ModuleBreakAudioScene { id, position -> calls += id to position }
        scene.update(snapshot(sequence = 1, broken = false))
        scene.update(snapshot(sequence = 2, broken = true))
        scene.update(snapshot(sequence = 3, broken = false))

        scene.update(snapshot(sequence = 4, broken = true))

        assertEquals(2, calls.size)
    }

    @Test
    fun `leaving space clears history without sounding an already broken module`() {
        val calls = mutableListOf<Pair<String, AudioPosition>>()
        val scene = ModuleBreakAudioScene { id, position -> calls += id to position }
        scene.update(snapshot(sequence = 1, broken = false))
        scene.update(snapshot(sequence = 2, broken = true, kind = RenderLocationKind.PLANET))

        scene.update(snapshot(sequence = 3, broken = true))

        assertTrue(calls.isEmpty())
    }

    private fun snapshot(
        sequence: Long,
        broken: Boolean,
        enabled: Boolean = true,
        moduleId: String = "shield_mk1",
        kind: RenderLocationKind = RenderLocationKind.SPACE,
    ) = RenderSnapshot(
        sequence = sequence,
        tick = sequence,
        systemId = "sol",
        worldPhase = RenderWorldPhase.PLANNING,
        ships = listOf(
            RenderShip(
                id = "player",
                player = true,
                position = RenderPoint(30f, 40f),
                heading = 0.0,
                speed = 0.0,
                hullHp = 100,
                maxHullHp = 100,
                shieldHp = 0,
                maxShieldHp = 0,
                modelId = "scout",
                modules = listOf(RenderModuleState(3, moduleId, enabled, 100, broken)),
            ),
        ),
        bodies = emptyList(),
        location = RenderLocation(kind = kind, systemId = "sol"),
    )
}
