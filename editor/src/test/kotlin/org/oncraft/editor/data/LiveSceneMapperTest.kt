package org.oncraft.editor.data

import org.junit.jupiter.api.Test
import org.oncraft.editor.model.NumberField
import org.oncraft.render.api.RenderBody
import org.oncraft.render.api.RenderBodyKind
import org.oncraft.render.api.RenderJumpPoint
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderShip
import org.oncraft.render.api.RenderShipDelta
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderSnapshotDelta
import org.oncraft.render.api.RenderWorldPhase
import org.oncraft.render.api.applyDelta
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveSceneMapperTest {

    private val mapper = LiveSceneMapper()

    @Test
    fun `snapshot maps system bodies ships and null unknowns`() {
        val scene = mapper.map(snapshot(sequence = 12, tick = 480))

        assertFalse(scene.demo)
        assertEquals("sol", scene.id)
        assertEquals("sol", scene.name)
        assertNull(scene.worldSize, "render contract does not carry a scene size")
        assertTrue(scene.assets.isEmpty(), "no live asset index exists yet")

        assertEquals("12", scene.stats.sequence)
        assertEquals("480", scene.stats.tick)
        assertEquals("planning", scene.stats.phase)
        assertEquals("2", scene.stats.ships)
        assertEquals("2", scene.stats.bodies)
        assertNull(scene.stats.triangles)
        assertNull(scene.stats.lodRings)
        assertNull(scene.stats.vram)
        assertNull(scene.stats.frameMs)
        assertNull(scene.stats.fps)
        assertNull(scene.stats.backend, "the editor must not claim a live wgpu backend")

        val bodies = assertNotNull(scene.node("bodies"))
        assertEquals(2, bodies.children.size)
        val earth = assertNotNull(scene.node("body:earth"))
        assertEquals("planet", earth.type)
        assertEquals("planet", earth.properties.first { it.label == "Kind" }.value)
        assertEquals("120.00", earth.properties.first { it.label == "Radius" }.value)

        val ships = assertNotNull(scene.node("ships"))
        assertEquals(2, ships.children.size)
        val player = assertNotNull(scene.node("ship:player"))
        assertEquals("player", player.properties.first { it.label == "Role" }.value)
        assertEquals("84 / 100", player.properties.first { it.label == "Hull" }.value)
        assertNull(
            player.properties.first { it.label == "Autopilot" }.value,
            "missing autopilot target stays null, not a demo point",
        )

        val jump = assertNotNull(scene.node("jump:gate-1"))
        assertEquals("vega", jump.type)
    }

    @Test
    fun `editor-only properties stay unknown and format as em dash`() {
        val scene = mapper.map(snapshot())

        assertNull(scene.terrain.lodDistance.value)
        assertNull(scene.terrain.chunkBudget.value)
        assertNull(scene.terrain.chunkSize)
        assertNull(scene.terrain.lodRings)
        assertNull(scene.terrain.heightmap)
        assertNull(scene.terrain.splatCache)
        assertTrue(scene.splatLayers.isEmpty())
        assertTrue(scene.surface.isEmpty())
        assertNull(scene.shadows.cascadeDistance.value)
        assertNull(scene.shadows.csm.value)
        assertNull(scene.water.level.value)
        assertNull(scene.water.waveScale.value)
        assertNull(scene.water.planarReflections.value)
        assertNull(scene.vegetation.density.value)
        assertNull(scene.vegetation.lod.value)
        assertNull(scene.vegetation.wind.value)
        assertNull(scene.vegetation.imposters.value)
        assertNull(scene.atmosphere.fogDensity.value)
        assertNull(scene.atmosphere.fogHeight.value)
        assertNull(scene.atmosphere.sunAzimuth.value)
        assertNull(scene.atmosphere.exposure.value)
        assertNull(scene.atmosphere.volumetricFog.value)

        assertEquals(NumberField.UNKNOWN, scene.terrain.lodDistance.format())
        assertEquals(NumberField.UNKNOWN, scene.water.level.format())
    }

    @Test
    fun `delta applied to a full snapshot updates live ship values`() {
        val base = snapshot(sequence = 1, tick = 100)
        val delta = RenderSnapshotDelta(
            sequence = 2,
            baseSequence = 1,
            tick = 140,
            ships = listOf(
                RenderShipDelta(
                    id = "player",
                    position = RenderPoint(9f, 8f),
                    hullHp = 42,
                    speed = 3.5,
                ),
            ),
        )

        val next = assertNotNull(base.applyDelta(delta))
        val scene = mapper.map(next)

        assertEquals("2", scene.stats.sequence)
        assertEquals("140", scene.stats.tick)
        val player = assertNotNull(scene.node("ship:player"))
        assertEquals("42 / 100", player.properties.first { it.label == "Hull" }.value)
        assertEquals("9.00, 8.00", player.properties.first { it.label == "Position" }.value)
        assertEquals("3.50", player.properties.first { it.label == "Speed" }.value)
    }

    private fun snapshot(sequence: Long = 1, tick: Long = 100) = RenderSnapshot(
        sequence = sequence,
        tick = tick,
        systemId = "sol",
        worldPhase = RenderWorldPhase.PLANNING,
        ships = listOf(
            RenderShip(
                id = "player",
                player = true,
                position = RenderPoint(1f, 2f),
                heading = 0.5,
                speed = 0.0,
                hullHp = 84,
                maxHullHp = 100,
                shieldHp = 0,
                maxShieldHp = 0,
                modelId = "scout",
            ),
            RenderShip(
                id = "pirate",
                player = false,
                position = RenderPoint(4f, 5f),
                heading = 1.0,
                speed = 2.0,
                hullHp = 50,
                maxHullHp = 50,
                shieldHp = 10,
                maxShieldHp = 10,
                modelId = "raider",
            ),
        ),
        bodies = listOf(
            RenderBody(
                id = "earth",
                kind = RenderBodyKind.PLANET,
                position = RenderPoint(10f, 20f),
                radius = 120f,
                modelId = "earth",
                orbitRadius = 300f,
            ),
            RenderBody(
                id = "luna",
                kind = RenderBodyKind.MOON,
                position = RenderPoint(11f, 21f),
                radius = 40f,
                modelId = "moon",
                orbitParentId = "earth",
            ),
        ),
        jumpPoints = listOf(
            RenderJumpPoint(
                id = "gate-1",
                targetSystemId = "vega",
                position = RenderPoint(50f, 60f),
                radius = 12f,
            ),
        ),
    )
}
