package org.oncraft.galaxy.engine

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.oncraft.core.errors.Result
import org.oncraft.galaxy.model.Facility
import org.oncraft.galaxy.model.Galaxy
import org.oncraft.galaxy.model.GalaxyState
import org.oncraft.galaxy.model.Route
import org.oncraft.galaxy.model.StarSystem
import org.oncraft.space.model.CelestialBody
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GalaxyEngineLocationTest {

    @Test
    fun `matchesLocation follows only the current system and facility`() = runBlocking {
        val (engine, galaxy) = TestFixtures.makeTestEngine()

        assertFalse(engine.matchesLocation("system:sol"))
        engine.start(galaxy)
        assertTrue(engine.matchesLocation("system:sol"))
        assertFalse(engine.matchesLocation("system:alpha_centauri"))
        assertFalse(engine.matchesLocation("facility:earth_spaceport"))

        engine.land("earth")
        assertFalse(engine.matchesLocation("facility:earth_spaceport"))
        engine.enterFacility("earth_spaceport")
        assertTrue(engine.matchesLocation("facility:earth_spaceport"))
        assertTrue(engine.matchesLocation("system:sol"))
        assertFalse(engine.matchesLocation("facility:earth_market"))

        engine.exitFacility()
        assertFalse(engine.matchesLocation("facility:earth_spaceport"))
        engine.takeOff()
        engine.travel("sol_to_ac")
        assertTrue(engine.matchesLocation("system:alpha_centauri"))
        assertFalse(engine.matchesLocation("system:sol"))
    }

    @Test
    fun `matchesLocation rejects unknown and malformed identifiers`() = runBlocking {
        val (engine, galaxy) = TestFixtures.makeTestEngine()
        engine.start(galaxy)
        engine.land("earth")
        engine.enterFacility("earth_spaceport")

        assertFalse(engine.matchesLocation("planet:earth"))
        assertFalse(engine.matchesLocation("facility:"))
        assertFalse(engine.matchesLocation("system:"))
        assertFalse(engine.matchesLocation("earth_spaceport"))
        assertFalse(engine.matchesLocation(""))
    }

    @Test
    fun `API default keeps legacy implementations location unaware`() {
        assertFalse(LegacyGalaxyEngine().matchesLocation("system:sol"))
    }

    private class LegacyGalaxyEngine : GalaxyEngineAPI {
        override suspend fun start(galaxy: Galaxy): Result<GalaxyState> = unused()
        override suspend fun current(): Result<GalaxyState> = unused()
        override suspend fun galaxy(): Result<Galaxy> = unused()
        override suspend fun currentSystem(): Result<StarSystem> = unused()
        override suspend fun currentCelestialBody(): Result<CelestialBody?> = unused()
        override suspend fun availableRoutes(): Result<List<Route>> = unused()
        override suspend fun travel(routeId: String, tick: Long): Result<GalaxyState> = unused()
        override suspend fun land(planetId: String, tick: Long): Result<GalaxyState> = unused()
        override suspend fun takeOff(tick: Long): Result<GalaxyState> = unused()
        override suspend fun enterFacility(facilityId: String, tick: Long): Result<Facility> = unused()
        override suspend fun exitFacility(tick: Long): Result<GalaxyState> = unused()
        override suspend fun restore(galaxy: Galaxy, state: GalaxyState): Result<GalaxyState> = unused()

        private fun unused(): Nothing = error("Not used by the default method test")
    }
}
