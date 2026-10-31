package org.oncraft.render.bridge

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.oncraft.app.system.SystemSession
import org.oncraft.galaxy.engine.GalaxyEngine
import org.oncraft.galaxy.engine.GalaxyEngineAPI
import org.oncraft.galaxy.model.Galaxy
import org.oncraft.galaxy.model.GalaxyState
import org.oncraft.render.api.RenderFacility
import org.oncraft.render.api.RenderLocation
import org.oncraft.render.api.RenderLocationKind
import org.oncraft.space.model.Facility
import org.oncraft.space.model.FacilityType
import org.oncraft.space.model.Planet
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.SystemState
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class LocationSnapshotProviderTest {
    @Test
    fun `refresh projects space location`() = runBlocking {
        // Arrange
        val engine = GalaxyEngine()
        val galaxy = galaxy()
        engine.start(galaxy)
        val provider = LocationSnapshotProvider(engine)

        // Act
        val error = provider.refresh(session(galaxy))

        // Assert
        assertNull(error)
        assertEquals(RenderLocation(kind = RenderLocationKind.SPACE, systemId = "sol"), provider.current())
    }

    @Test
    fun `refresh projects planet location and facilities`() = runBlocking {
        // Arrange
        val engine = GalaxyEngine()
        val galaxy = galaxy()
        engine.start(galaxy)
        engine.land("earth")
        val provider = LocationSnapshotProvider(engine)

        // Act
        val error = provider.refresh(session(galaxy))

        // Assert
        assertNull(error)
        assertEquals(
            RenderLocation(
                kind = RenderLocationKind.PLANET,
                systemId = "sol",
                planetId = "earth",
                facilities = listOf(
                    RenderFacility("spaceport", "Spaceport", "SPACEPORT", "hub-dialogue", "hub-npc"),
                    RenderFacility("bar", "Bar", "BAR"),
                ),
            ),
            provider.current(),
        )
    }

    @Test
    fun `refresh projects facility location`() = runBlocking {
        // Arrange
        val engine = GalaxyEngine()
        val galaxy = galaxy()
        engine.start(galaxy)
        engine.land("earth")
        engine.enterFacility("spaceport")
        val provider = LocationSnapshotProvider(engine)

        // Act
        val error = provider.refresh(session(galaxy))

        // Assert
        assertNull(error)
        assertEquals(RenderLocationKind.FACILITY, provider.current().kind)
        assertEquals("earth", provider.current().planetId)
        assertEquals("spaceport", provider.current().facilityId)
        assertEquals(listOf("spaceport", "bar"), provider.current().facilities.map { it.id })
    }

    @Test
    fun `refresh propagates cancellation`() = runBlocking {
        // Arrange
        val engine = object : GalaxyEngineAPI by GalaxyEngine() {
            override suspend fun current() = throw CancellationException("refresh cancelled")
        }
        val provider = LocationSnapshotProvider(engine)

        // Act / Assert
        kotlin.test.assertFailsWith<CancellationException> {
            provider.refresh(session(galaxy()))
        }
        Unit
    }

    @Test
    fun `refresh failure returns protocol error and successful retry replaces cached projection`() = runBlocking {
        // Arrange
        val engine = GalaxyEngine()
        val galaxy = galaxy()
        engine.start(galaxy)
        val session = session(galaxy)
        val provider = LocationSnapshotProvider(engine)
        assertNull(provider.refresh(session))
        val cached = provider.current()
        val space = engine.current().getOrThrow()
        engine.restore(galaxy, GalaxyState.Active("test", "sol", currentPlanetId = "missing"))

        // Act
        val error = provider.refresh(session)

        // Assert
        assertEquals("LOCATION_REFRESH_FAILED", assertNotNull(error).code)
        assertEquals(cached, provider.current())

        // Act / Assert: retry publishes no stale planet projection.
        engine.restore(galaxy, space)
        assertNull(provider.refresh(session))
        assertEquals(RenderLocation(kind = RenderLocationKind.SPACE, systemId = "sol"), provider.current())
    }

    private fun galaxy(): Galaxy {
        val system = StarSystem(
            id = "sol",
            planets = listOf(
                Planet(
                    id = "earth",
                    facilities = listOf(
                        Facility(
                            "spaceport",
                            "Spaceport",
                            FacilityType.SPACEPORT,
                            hubDialogueId = "hub-dialogue",
                            hubNpcId = "hub-npc",
                        ),
                        Facility("bar", "Bar", FacilityType.BAR),
                    ),
                ),
            ),
        )
        return Galaxy(
            id = "test",
            title = "Test",
            startSystemId = "sol",
            systems = mapOf("sol" to system),
            routes = emptyList(),
        )
    }

    private fun session(galaxy: Galaxy): SystemSession {
        val system = galaxy.systems.getValue("sol")
        return SystemSession(
            map = system,
            playerShipId = "player",
            initialState = SystemState("sol"),
        )
    }
}
