package org.oncraft.app.source

import org.junit.jupiter.api.Test
import org.oncraft.entity.model.Coordinates
import org.oncraft.galaxy.model.Galaxy
import org.oncraft.space.model.GalaxyCoordinates
import org.oncraft.space.model.JumpPoint
import org.oncraft.space.model.JumpZoneGeometry
import org.oncraft.space.model.StarSystem
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Jump zones are computed at load time, not left where the content author
 * happened to draw them.
 *
 * JumpZoneGeometry knew how to compute the direction but was never called
 * from production code: all 14 jump points in JSON had hard-coded
 * coordinates. The jump to Sirius sat on the west while Sirius is east.
 *
 * This test checks REAL content (the systems dir under content): after
 * resolveJumpZones the sol to sirius zone lies on the map border and
 * points at Sirius.
 */
class FileGalaxySourceJumpZoneResolutionTest {

    private val projectRoot = java.io.File(
        System.getProperty("oncraft.projectRoot") ?: "..",
    )

    @org.junit.jupiter.api.BeforeEach
    fun requireContent() {
        org.junit.jupiter.api.Assumptions.assumeTrue(
            java.io.File(projectRoot, "content/galaxy/milky_way.json").isFile,
            "private content/galaxy is not present",
        )
    }

    private fun source() = FileGalaxySource(
        projectRoot.toPath(),
        java.io.File(projectRoot, "content/systems").toPath(),
    )

    private fun readGalaxy(): Galaxy {
        val json = java.nio.file.Files.readString(
            java.io.File(projectRoot, "content/galaxy/milky_way.json").toPath(),
            Charsets.UTF_8,
        )
        val mapper = com.fasterxml.jackson.databind.ObjectMapper()
            .registerModule(com.fasterxml.jackson.module.kotlin.KotlinModule.Builder().build())
            .configure(
                com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES,
                false,
            )
        return mapper.readValue(json, Galaxy::class.java)
    }

    private fun resolvedRealGalaxy(): Galaxy {
        val stub = readGalaxy()
        val src = source()
        val loaded = stub.copy(
            systems = stub.systems.mapValues { (id, s) -> src.loadSystemForTest(id, s) },
        )
        // Страховка от тихого фолбэка на stub: если разбор упал,
        // дальше тесты падают с невнятным NoSuchElement.
        val sol = loaded.systems.getValue("sol")
        check(sol.jumpPoints.isNotEmpty()) {
            "sol loaded without jump points - content parse failed, check JumpPoint defaults"
        }
        return src.resolveJumpZones(loaded)
    }

    @Test
    fun `sol to sirius zone points at sirius, not the opposite side`() {
        val galaxy = resolvedRealGalaxy()
        val sol = galaxy.systems.getValue("sol")
        val sirius = galaxy.systems.getValue("sirius")
        val jp = sol.jumpPoints.first { it.targetSystemId == "sirius" }

        val c = JumpZoneGeometry.center(sol)
        val dx = jp.coordinates.x - c.x
        val dy = jp.coordinates.y - c.y
        val zoneAngle = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble()))
        val galaxyAngle = Math.toDegrees(JumpZoneGeometry.angleTowards(sol, sirius))

        var delta = zoneAngle - galaxyAngle
        delta = ((delta % 360) + 540) % 360 - 180
        assertTrue(
            abs(delta) <= 1.0,
            "sol->sirius zone must face Sirius: zone=$zoneAngle deg, sirius=$galaxyAngle deg, delta=$delta deg",
        )
    }

    @Test
    fun `every jump zone in real content lies on the map border`() {
        val galaxy = resolvedRealGalaxy()
        galaxy.systems.values.forEach { system ->
            val c = JumpZoneGeometry.center(system)
            val r = JumpZoneGeometry.borderRadius(system)
            system.jumpPoints.forEach { jp ->
                val dist = kotlin.math.hypot(
                    (jp.coordinates.x - c.x).toDouble(),
                    (jp.coordinates.y - c.y).toDouble(),
                )
                assertTrue(
                    abs(dist - r) <= 2.0,
                    "${system.id}/${jp.id}: zone is not on the border (dist=$dist, expected $r)",
                )
            }
        }
    }

    @Test
    fun `all jump points of real content lost explicit coordinates`() {
        val galaxy = resolvedRealGalaxy()
        val explicit = galaxy.systems.values
            .flatMap { it.jumpPoints }
            .filter { it.coordinatesExplicit }
        assertTrue(
            explicit.isEmpty(),
            "content must not keep explicit coordinates: ${explicit.map { it.id }}",
        )
    }

    @Test
    fun `zones within bounds after resolution`() {
        val galaxy = resolvedRealGalaxy()
        galaxy.systems.values.forEach { system ->
            assertTrue(
                JumpZoneGeometry.zonesWithinBounds(system, galaxy.systems),
                "${system.id}: zones went outside the map",
            )
        }
    }

    @Test
    fun `explicit coordinates still win over computation`() {
        val sol = StarSystem(
            id = "sol",
            width = 1000,
            height = 1000,
            galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
            jumpPoints = listOf(
                JumpPoint(
                    id = "manual",
                    targetSystemId = "far",
                    coordinates = Coordinates(7, 8),
                    radius = 20,
                    coordinatesExplicit = true,
                ),
            ),
        )
        val far = StarSystem(
            id = "far",
            width = 1000,
            height = 1000,
            galaxyCoordinates = GalaxyCoordinates(10.0, 0.0),
        )
        val galaxy = Galaxy(
            id = "g",
            title = "g",
            startSystemId = "sol",
            systems = mapOf("sol" to sol, "far" to far),
            routes = emptyList(),
        )

        val resolved = source().resolveJumpZones(galaxy)
        assertEquals(
            Coordinates(7, 8),
            resolved.systems.getValue("sol").jumpPoints.single().coordinates,
            "manual author layout must not be overwritten",
        )
    }
}
