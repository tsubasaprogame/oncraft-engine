package org.oncraft.app.slices.session.location

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Test
import org.oncraft.app.system.SystemSession
import org.oncraft.core.errors.Result
import org.oncraft.entity.model.Coordinates
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.event.engine.InMemoryEventStore
import org.oncraft.event.model.FacilityEnteredEvent
import org.oncraft.event.model.FacilityLeftEvent
import org.oncraft.event.model.PlanetLandedEvent
import org.oncraft.event.model.PlanetTookOffEvent
import org.oncraft.galaxy.engine.GalaxyEngine
import org.oncraft.galaxy.model.Galaxy
import org.oncraft.galaxy.model.GalaxyState
import org.oncraft.session.api.WorldPhase
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.Facility
import org.oncraft.space.model.FacilityType
import org.oncraft.space.model.Moon
import org.oncraft.space.model.Orbit
import org.oncraft.space.model.Planet
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import org.oncraft.tick.model.GameTime
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class LocationTransitionServiceTest {

    @Test
    fun `plan targets distant planet and starts approach without changing location or time`() = runBlocking {
        val f = fixture()
        val before = f.current()

        val result = f.service.plan("earth")

        val plan = assertIs<Result.Success<LandingPlan>>(result).value
        assertEquals(LandingPlan("sol", "earth", null, Coordinates(553, 500)), plan)
        assertEquals(plan.approach, f.session.playerShip()?.targetCoordinates)
        assertEquals(WorldPhase.RESOLVING, f.session.worldPhase)
        assertEquals(before, f.current())
        assertEquals(7L, f.session.gameTime.tick)
        assertEquals(17L, f.session.state.tick)
        assertTrue(f.events.all().isEmpty())
    }

    @Test
    fun `plan resolves moon parent and approach`() = runBlocking {
        val f = fixture()

        val result = f.service.plan("moon")

        val plan = assertIs<Result.Success<LandingPlan>>(result).value
        assertEquals(LandingPlan("sol", "moon", "earth", Coordinates(625, 510)), plan)
        assertEquals(plan.approach, f.session.playerShip()?.targetCoordinates)
        assertEquals(7L, f.session.gameTime.tick)
        assertEquals(17L, f.session.state.tick)
    }

    @Test
    fun `plan continues an already resolving turn`() = runBlocking {
        val f = fixture()
        f.session.startTurn()
        val remaining = f.session.worldTickRemaining

        val result = f.service.plan("earth")

        assertIs<Result.Success<LandingPlan>>(result)
        assertEquals(WorldPhase.RESOLVING, f.session.worldPhase)
        assertEquals(remaining, f.session.worldTickRemaining)
        assertEquals(7L, f.session.gameTime.tick)
        assertEquals(17L, f.session.state.tick)
    }

    @Test
    fun `plan rejects unknown target without side effects`() = runBlocking {
        val f = fixture()
        val before = f.current()

        val result = f.service.plan("unknown")

        assertIs<Result.Failure>(result)
        assertEquals(before, f.current())
        assertNull(f.session.playerShip()?.targetCoordinates)
        assertEquals(WorldPhase.PLANNING, f.session.worldPhase)
        assertEquals(7L, f.session.gameTime.tick)
        assertEquals(17L, f.session.state.tick)
        assertTrue(f.events.all().isEmpty())
    }

    @Test
    fun `plan rejects missing session without changing galaxy`() = runBlocking {
        val f = fixture(hasSession = false)
        val before = f.current()

        val result = f.service.plan("earth")

        assertIs<Result.Failure>(result)
        assertEquals(before, f.current())
        assertTrue(f.events.all().isEmpty())
    }

    @Test
    fun `plan rejects missing player ship`() = runBlocking {
        val f = fixture(includePlayer = false)

        val result = f.service.plan("earth")

        assertIs<Result.Failure>(result)
        assertEquals(7L, f.session.gameTime.tick)
        assertEquals(17L, f.session.state.tick)
        assertTrue(f.events.all().isEmpty())
    }

    @Test
    fun `plan rejects non-space location`() = runBlocking {
        val f = fixture()
        f.galaxy.land("earth").getOrThrow()
        val before = f.current()

        val result = f.service.plan("earth")

        assertIs<Result.Failure>(result)
        assertEquals(before, f.current())
        assertEquals(7L, f.session.gameTime.tick)
    }

    @Test
    fun `completeLanding rejects premature arrival without clearing autopilot or charging time`() = runBlocking {
        val f = fixture()
        f.session.setAutopilotTarget(Coordinates(900, 500)).getOrThrow()
        val before = f.current()

        val result = f.service.completeLanding("earth")

        assertIs<Result.Failure>(result)
        assertEquals(before, f.current())
        assertEquals(Coordinates(900, 500), f.session.playerShip()?.targetCoordinates)
        assertEquals(7L, f.session.gameTime.tick)
        assertEquals(17L, f.session.state.tick)
        assertTrue(f.events.all().isEmpty())
    }

    @Test
    fun `completeLanding lands once and charges exactly one hour`() = runBlocking {
        val f = fixture(playerX = 510)
        f.session.requestLanding("earth", Coordinates(510, 500)).getOrThrow()
        val before = f.current()

        val result = f.service.completeLanding("earth")

        val landed = assertIs<Result.Success<GalaxyState>>(result).value
        assertEquals("earth", landed.currentPlanetId)
        assertEquals(before.fuel, landed.fuel)
        assertEquals(before.visitedSystemIds, landed.visitedSystemIds)
        assertEquals(landed, f.current())
        assertEquals(97L, f.session.gameTime.tick)
        assertEquals(17L, f.session.state.tick)
        assertEquals(Coordinates(500, 500), f.session.playerShip()?.coordinates)
        assertEquals(Velocity.ZERO, f.session.playerShip()?.velocity)
        assertNull(f.session.playerShip()?.targetCoordinates)
        assertNull(f.session.landingIntent)
        assertNull(f.session.pendingPlayerDocking)
        assertEquals(1, f.events.all().filterIsInstance<PlanetLandedEvent>().size)
    }

    @Test
    fun `failed completion clears domain pending without charging time`() = runBlocking {
        val f = fixture(playerX = 900)
        f.session.requestLanding("earth", Coordinates(532, 500)).getOrThrow()

        assertIs<Result.Failure>(f.service.completeLanding("earth"))

        assertNull(f.session.landingIntent)
        assertNull(f.session.pendingPlayerDocking)
        assertEquals(7L, f.session.gameTime.tick)
        assertTrue(f.events.all().filterIsInstance<PlanetLandedEvent>().isEmpty())
    }

    @Test
    fun `completeLanding ends planning combat before landing and charges one hour`() = runBlocking {
        val f = fixture(playerX = 510, withEnemy = true)
        f.session.setAutopilotTarget(Coordinates(510, 500)).getOrThrow()
        f.session.startCombat("enemy").getOrThrow()

        val result = f.service.completeLanding("earth")

        assertIs<Result.Success<GalaxyState>>(result)
        assertNull(f.session.combatState)
        assertEquals("earth", f.current().currentPlanetId)
        assertEquals(97L, f.session.gameTime.tick)
        assertEquals(17L, f.session.state.tick)
        assertEquals(1, f.events.all().filterIsInstance<PlanetLandedEvent>().size)
    }

    @Test
    fun `completeLanding preserves resolving combat and aborts without charging time`() = runBlocking {
        val f = fixture(playerX = 510, withEnemy = true)
        f.session.setAutopilotTarget(Coordinates(510, 500)).getOrThrow()
        f.session.startCombat("enemy").getOrThrow()
        f.session.startTurn().getOrThrow()
        val before = f.current()

        val result = f.service.completeLanding("earth")

        assertIs<Result.Failure>(result)
        assertEquals(before, f.current())
        assertEquals(WorldPhase.RESOLVING, f.session.worldPhase)
        assertTrue(f.session.inCombat)
        assertEquals(Coordinates(510, 500), f.session.playerShip()?.targetCoordinates)
        assertEquals(7L, f.session.gameTime.tick)
        assertEquals(17L, f.session.state.tick)
        assertTrue(f.events.all().filterIsInstance<PlanetLandedEvent>().isEmpty())
    }

    @Test
    fun `completeLanding land failure does not teleport or charge time`() = runBlocking {
        val f = fixture(playerX = 510, currentSystemId = "other")
        f.session.setAutopilotTarget(Coordinates(510, 500)).getOrThrow()
        val before = f.current()
        val beforePosition = f.session.playerShip()?.coordinates
        val beforeVelocity = f.session.playerShip()?.velocity

        val result = f.service.completeLanding("earth")

        assertIs<Result.Failure>(result)
        assertEquals(before, f.current())
        assertEquals(beforePosition, f.session.playerShip()?.coordinates)
        assertEquals(beforeVelocity, f.session.playerShip()?.velocity)
        assertNull(f.session.playerShip()?.targetCoordinates)
        assertEquals(7L, f.session.gameTime.tick)
        assertEquals(17L, f.session.state.tick)
        assertTrue(f.events.all().isEmpty())
    }

    @Test
    fun `repeated completeLanding is rejected without changing time or emitting another event`() = runBlocking {
        val f = fixture(playerX = 510)
        f.service.completeLanding("earth").getOrThrow()
        val landed = f.current()

        val result = f.service.completeLanding("earth")

        assertIs<Result.Failure>(result)
        assertEquals(landed, f.current())
        assertEquals(97L, f.session.gameTime.tick)
        assertEquals(17L, f.session.state.tick)
        assertEquals(1, f.events.all().filterIsInstance<PlanetLandedEvent>().size)
    }

    @Test
    fun `takeoff charges one hour without world tick or second teleport`() = runBlocking {
        val f = fixture(playerX = 510)
        f.galaxy.land("earth").getOrThrow()
        f.session.teleportPlayerTo("earth").getOrThrow()
        val stateBefore = f.session.state

        val result = f.service.takeoff()

        val space = assertIs<Result.Success<GalaxyState>>(result).value
        assertNull(space.currentPlanetId)
        assertNull(space.currentFacilityId)
        assertEquals(97L, f.session.gameTime.tick)
        assertSame(stateBefore, f.session.state)
        assertEquals(17L, f.session.state.tick)
        assertEquals(1, f.events.all().filterIsInstance<PlanetTookOffEvent>().size)
    }

    @Test
    fun `takeoff missing session fails before galaxy mutation`() = runBlocking {
        val f = fixture(playerX = 510, hasSession = false)
        f.galaxy.land("earth").getOrThrow()
        val before = f.current()

        val result = f.service.takeoff()

        assertIs<Result.Failure>(result)
        assertEquals(before, f.current())
        assertTrue(f.events.all().filterIsInstance<PlanetTookOffEvent>().isEmpty())
    }

    @Test
    fun `facility failures preserve location and time`() = runBlocking {
        val f = fixture(playerX = 510)
        f.galaxy.land("earth").getOrThrow()
        val before = f.current()

        val enter = f.service.enterFacility("unknown")
        val leave = f.service.leaveFacility()

        assertIs<Result.Failure>(enter)
        assertIs<Result.Failure>(leave)
        assertEquals(before, f.current())
        assertEquals(7L, f.session.gameTime.tick)
        assertEquals(17L, f.session.state.tick)
        assertTrue(f.events.all().filterIsInstance<FacilityEnteredEvent>().isEmpty())
        assertTrue(f.events.all().filterIsInstance<FacilityLeftEvent>().isEmpty())
    }

    @Test
    fun `full transition loop costs exactly two hours and emits each event once`() = runBlocking {
        val f = fixture(playerX = 510)

        f.service.plan("earth").getOrThrow()
        assertEquals(WorldPhase.PLANNING, f.session.worldPhase)
        assertEquals(7L, f.session.gameTime.tick)
        f.service.completeLanding("earth").getOrThrow()
        assertEquals(97L, f.session.gameTime.tick)
        val entered = f.service.enterFacility("earth_spaceport").getOrThrow()
        assertEquals("earth_spaceport", entered.id)
        assertEquals("earth_spaceport", f.current().currentFacilityId)
        assertEquals(97L, f.session.gameTime.tick)
        f.service.leaveFacility().getOrThrow()
        assertNull(f.current().currentFacilityId)
        assertEquals(97L, f.session.gameTime.tick)
        f.service.takeoff().getOrThrow()

        val space = f.current()
        assertNull(space.currentPlanetId)
        assertNull(space.currentFacilityId)
        assertEquals(setOf("sol"), space.visitedSystemIds)
        assertEquals(20, space.fuel)
        assertEquals(187L, f.session.gameTime.tick)
        assertEquals(17L, f.session.state.tick)
        assertEquals(1, f.events.all().filterIsInstance<PlanetLandedEvent>().size)
        assertEquals(1, f.events.all().filterIsInstance<FacilityEnteredEvent>().size)
        assertEquals(1, f.events.all().filterIsInstance<FacilityLeftEvent>().size)
        assertEquals(1, f.events.all().filterIsInstance<PlanetTookOffEvent>().size)
    }

    @Test
    fun `location calls are serialized by the supplied transition mutex`() = runBlocking {
        val mutex = Mutex()
        val f = fixture(playerX = 510, transitionMutex = mutex)
        f.service.completeLanding("earth").getOrThrow()
        f.service.enterFacility("earth_spaceport").getOrThrow()

        val pending = mutex.withLock {
            val call = async(start = CoroutineStart.UNDISPATCHED) { f.service.leaveFacility() }
            assertTrue(!call.isCompleted)
            call
        }

        withTimeout(1_000) { pending.await().getOrThrow() }
        assertNull(f.current().currentFacilityId)
    }

    private suspend fun fixture(
        playerX: Int = 900,
        includePlayer: Boolean = true,
        currentSystemId: String = "sol",
        withEnemy: Boolean = false,
        hasSession: Boolean = true,
        transitionMutex: Mutex = Mutex(),
    ): Fixture {
        val events = InMemoryEventStore()
        val eventBus = InMemoryEventBus(events)
        val galaxy = GalaxyEngine(eventBus)
        val sol = systemMap()
        val other = StarSystem(id = "other", name = "Other")
        val model = Galaxy(
            id = "galaxy",
            title = "Test galaxy",
            startSystemId = "sol",
            startFuel = 20,
            systems = mapOf("sol" to sol, "other" to other),
            routes = emptyList(),
        )
        galaxy.start(model).getOrThrow()
        if (currentSystemId != "sol") {
            galaxy.restore(
                model,
                GalaxyState.Active(
                    galaxyId = model.id,
                    currentSystemId = currentSystemId,
                    fuel = 20,
                    visitedSystemIds = setOf(currentSystemId),
                ),
            ).getOrThrow()
        }
        val ships = buildMap {
            if (includePlayer) put("player", ship("player", playerX, 500))
            if (withEnemy) put("enemy", ship("enemy", 100, 100))
        }
        val session = SystemSession(
            map = sol,
            playerShipId = "player",
            initialState = SystemState(systemId = "sol", ships = ships, tick = 17),
            time = GameTime(tick = 7),
            eventBus = eventBus,
        )
        val service = LocationTransitionService(galaxy, transitionMutex = transitionMutex) {
            if (hasSession) session else null
        }
        return Fixture(galaxy, session, service, events)
    }

    private fun systemMap() = StarSystem(
        id = "sol",
        name = "Sol",
        width = 1200,
        height = 1000,
        planets = listOf(
            Planet(
                id = "earth",
                name = "Earth",
                coordinates = Coordinates(500, 500),
                radius = 100,
                facilities = listOf(Facility("earth_spaceport", "Spaceport", FacilityType.SPACEPORT)),
                moons = listOf(
                    Moon(
                        id = "moon",
                        name = "Moon",
                        radius = 20,
                        orbit = Orbit(radius = 100.0, periodTicks = 1000),
                    ),
                ),
            ),
        ),
    )

    private fun ship(id: String, x: Int, y: Int) = ShipInSpace(
        shipId = id,
        ship = ShipInstance(id = id, templateId = "scout", name = id),
        coordinates = Coordinates(x, y),
        velocity = Velocity(3.0, 4.0),
    )

    private data class Fixture(
        val galaxy: GalaxyEngine,
        val session: SystemSession,
        val service: LocationTransitionService,
        val events: InMemoryEventStore,
    ) {
        suspend fun current(): GalaxyState = galaxy.current().getOrThrow()
    }
}
