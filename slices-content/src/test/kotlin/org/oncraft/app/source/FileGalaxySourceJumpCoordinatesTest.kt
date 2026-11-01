package org.oncraft.app.source

import org.junit.jupiter.api.Test
import org.oncraft.entity.model.Coordinates
import org.oncraft.space.model.GalaxyCoordinates
import org.oncraft.space.model.JumpPoint
import org.oncraft.space.model.StarSystem
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Загрузчик помечает, какие jump point задали координаты вручную.
 *
 * Без флага `coordinatesExplicit` расчётная зона из `JumpZoneGeometry`
 * всегда перетирала бы ручную раскладку: у `coordinates` есть дефолт
 * `(0,0)`, и «не задано» неотличимо от «задано в ноль».
 *
 * Проверяем `markExplicitCoordinates` напрямую: `load()` — suspend,
 * а в тестовом classpath модуля нет корутин.
 */
class FileGalaxySourceJumpCoordinatesTest {

    private val mapper = com.fasterxml.jackson.databind.ObjectMapper()
        .registerModule(com.fasterxml.jackson.module.kotlin.KotlinModule.Builder().build())
        .configure(
            com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
            false,
        )

    private fun source() = FileGalaxySource(
        java.nio.file.Paths.get("."),
        java.nio.file.Paths.get("."),
    )

    private fun systemWith(jumpPoints: List<JumpPoint>) = StarSystem(
        id = "sol",
        width = 1000,
        height = 1000,
        galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
        jumpPoints = jumpPoints,
    )

    @Test
    fun `explicit coordinates are marked as explicit`() {
        val json = """
            {
              "id": "sol",
              "jumpPoints": [
                {"id": "jp_a", "targetSystemId": "other", "coordinates": {"x": 950, "y": 500}, "radius": 20}
              ]
            }
        """.trimIndent()
        val system = systemWith(
            listOf(JumpPoint("jp_a", "other", Coordinates(950, 500), 20, coordinatesExplicit = true))
        )

        val marked = source().markExplicitCoordinates(system, json)
        val jp = marked.jumpPoints.single()
        assertTrue(jp.coordinatesExplicit, "координаты из JSON обязаны остаться явными")
        assertEquals(950, jp.coordinates.x)
        assertEquals(500, jp.coordinates.y)
    }

    @Test
    fun `missing coordinates are marked as computed`() {
        val json = """
            {
              "id": "sol",
              "jumpPoints": [
                {"id": "jp_b", "targetSystemId": "other", "radius": 20}
              ]
            }
        """.trimIndent()
        // Десериализация даёт (0,0), но флаг по умолчанию true — загрузчик
        // обязан сбросить его, иначе зона не будет вычисляться.
        val system = systemWith(
            listOf(JumpPoint("jp_b", "other", Coordinates(0, 0), 20, coordinatesExplicit = true))
        )

        val marked = source().markExplicitCoordinates(system, json)
        assertTrue(
            !marked.jumpPoints.single().coordinatesExplicit,
            "без coordinates в JSON зона должна считаться вычисляемой",
        )
    }

    @Test
    fun `mixed jump points are classified independently`() {
        val json = """
            {
              "id": "sol",
              "jumpPoints": [
                {"id": "manual", "targetSystemId": "a", "coordinates": {"x": 100, "y": 100}},
                {"id": "auto", "targetSystemId": "b"}
              ]
            }
        """.trimIndent()
        val system = systemWith(
            listOf(
                JumpPoint("manual", "a", Coordinates(100, 100), 20, coordinatesExplicit = true),
                JumpPoint("auto", "b", Coordinates(0, 0), 20, coordinatesExplicit = true),
            )
        )

        val marked = source().markExplicitCoordinates(system, json)
        val byId = marked.jumpPoints.associateBy { it.id }
        assertTrue(byId.getValue("manual").coordinatesExplicit, "ручная — осталась явной")
        assertTrue(!byId.getValue("auto").coordinatesExplicit, "без координат — вычисляемая")
    }

    @Test
    fun `broken json does not throw and keeps the system`() {
        val system = systemWith(
            listOf(JumpPoint("jp", "other", Coordinates(5, 5), 20, coordinatesExplicit = true))
        )
        val marked = source().markExplicitCoordinates(system, "{ это не json")
        assertEquals(system, marked, "битый JSON — не повод ронять загрузку")
    }

    @Test
    fun `system without jumpPoints is returned unchanged`() {
        val json = """{"id": "sol"}"""
        val system = systemWith(emptyList())
        assertEquals(system, source().markExplicitCoordinates(system, json))
    }
}
