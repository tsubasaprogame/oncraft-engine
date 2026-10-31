package org.oncraft.render.bridge

import org.junit.jupiter.api.Test
import org.oncraft.render.api.DEFAULT_RENDER_LINE_LIMIT
import org.oncraft.render.api.RenderJson
import org.oncraft.render.api.RenderPoint
import org.oncraft.render.api.RenderShip
import org.oncraft.render.api.RenderSnapshot
import org.oncraft.render.api.RenderWeapon
import org.oncraft.render.api.RenderWorldPhase
import kotlin.test.assertEquals
import kotlin.test.assertSame

class BenchmarkSceneTest {
    @Test
    fun `requested load produces exact unique ship counts without mutating the source`() {
        // Arrange
        val source = snapshot()

        // Act
        val results = listOf(30, 100, 250, 1000).map { count ->
            BenchmarkScene.withShipCount(source, count)
        }

        // Assert
        assertEquals(1, source.ships.size)
        results.forEachIndexed { index, result ->
            val expectedCount = listOf(30, 100, 250, 1000)[index]
            assertEquals(expectedCount, result.ships.size)
            assertEquals(expectedCount, result.ships.map { it.id }.distinct().size)
            assertEquals(1, result.ships.count { it.player })
            assertEquals(source.ships.first(), result.ships.first())
            assertEquals(expectedCount, result.ships.map { it.position }.distinct().size)
        }
    }

    @Test
    fun `disabled load preserves the original snapshot`() {
        // Arrange
        val source = snapshot()

        // Act
        val result = BenchmarkScene.withShipCount(source, 0)

        // Assert
        assertSame(source, result)
    }

    @Test
    fun `empty scene cannot invent a ship template`() {
        // Arrange
        val source = snapshot().copy(ships = emptyList())

        // Act
        val result = BenchmarkScene.withShipCount(source, 30)

        // Assert
        assertSame(source, result)
    }

    @Test
    fun `ship count property defaults to disabled and accepts a positive load`() {
        // Act and Assert
        assertEquals(0, BenchmarkScene.parseShipCount(null))
        assertEquals(250, BenchmarkScene.parseShipCount("250"))
    }

    @Test
    fun `negative ship count is rejected`() {
        // Act and Assert
        kotlin.test.assertFailsWith<IllegalArgumentException> {
            BenchmarkScene.parseShipCount("-1")
        }
    }

    @Test
    fun `all benchmark scenes fit the bounded transport line`() {
        // Arrange
        val source = snapshot()

        // Act
        val encoded = listOf(30, 100, 250, 1000).map { count ->
            RenderJson.encode(BenchmarkScene.withShipCount(source, count))
        }

        // Assert
        assertEquals(true, encoded.last().length > 65_536)
        encoded.forEach { line -> assertEquals(true, line.length <= DEFAULT_RENDER_LINE_LIMIT) }
    }

    @Test
    fun `largest benchmark scene fits the bounded transport line`() {
        // Arrange
        val source = snapshot()

        // Act
        val encoded = RenderJson.encode(BenchmarkScene.withShipCount(source, 42_000))

        // Assert
        assertEquals(
            true,
            encoded.length <= DEFAULT_RENDER_LINE_LIMIT,
            "Encoded 42000-ship line has ${encoded.length} characters; limit is $DEFAULT_RENDER_LINE_LIMIT",
        )
    }

    @Test
    fun `synthetic ships omit module state that the renderer does not use`() {
        // Arrange
        val player = snapshot().ships.first().copy(
            modules = listOf(org.oncraft.render.api.RenderModuleState(0, "laser_mk1", true, 100)),
        )
        val source = snapshot().copy(ships = listOf(player))

        // Act
        val result = BenchmarkScene.withShipCount(source, 30)

        // Assert
        assertEquals(1, result.ships.first().modules.size)
        assertEquals(1, source.ships.first().modules.size)
        assertEquals(true, result.ships.drop(1).all { it.modules.isEmpty() })
    }

    @Test
    fun `synthetic ships do not inherit resolved player weapons`() {
        // Arrange
        val player = snapshot().ships.first().copy(
            weapons = listOf(RenderWeapon(7, "missile_mk2", 30, 400, 20, "EXPLOSIVE")),
        )
        val source = snapshot().copy(ships = listOf(player))

        // Act
        val result = BenchmarkScene.withShipCount(source, 30)

        // Assert
        assertEquals(1, result.ships.first().weapons.size)
        assertEquals(1, source.ships.first().weapons.size)
        assertEquals(true, result.ships.drop(1).all { it.weapons.isEmpty() })
    }

    private fun snapshot(): RenderSnapshot = RenderSnapshot(
        sequence = 1,
        tick = 0,
        systemId = "sol",
        worldPhase = RenderWorldPhase.PLANNING,
        ships = listOf(
            RenderShip(
                id = "player",
                player = true,
                position = RenderPoint(10f, 20f),
                heading = 0.0,
                speed = 0.0,
                hullHp = 100,
                maxHullHp = 100,
                shieldHp = 50,
                maxShieldHp = 50,
                modelId = "scout",
                modules = emptyList(),
            ),
        ),
        bodies = emptyList(),
    )
}
