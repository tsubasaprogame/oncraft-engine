package org.oncraft.app.system

import org.oncraft.entity.model.Coordinates
import org.oncraft.flight.engine.FlightEngine
import org.oncraft.physics.BodyDef
import org.oncraft.physics.BodyType
import org.oncraft.physics.Circle
import org.oncraft.physics.Impact
import org.oncraft.physics.Transform
import org.oncraft.physics.Vec2
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.GalaxyCoordinates
import org.oncraft.space.model.Moon
import org.oncraft.space.model.Orbit
import org.oncraft.space.model.Planet
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.DynamicPhysicsBodySnapshot
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemPhysicsSnapshot
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SystemPhysicsAdapterTest {

    @Test
    fun `ephemerides interpolate across two fixed substeps`() {
        val planet = Planet(
            id = "planet",
            coordinates = Coordinates(0, 0),
            radius = 10,
            orbit = Orbit(radius = 100.0, periodTicks = 4),
            moons = listOf(
                Moon(
                    id = "moon",
                    radius = 2,
                    orbit = Orbit(radius = 20.0, periodTicks = 8, phase0 = 1.0),
                ),
            ),
        )
        val initial = SystemState(systemId = "sys")
        val adapter = SystemPhysicsAdapter(map(planets = listOf(planet)), initial)

        val midpointPlanet = adapter.celestialPoseAtSubstep("planet", startTick = 0, substep = 1)
        val midpointMoon = adapter.celestialPoseAtSubstep("moon", startTick = 0, substep = 1)
        val result = adapter.advance(initial, initial.advanceTick())

        assertEquals(2L,adapter.executedSubsteps)
        assertEquals(
            (planet.positionAtFloat(0).first + planet.positionAtFloat(1).first) / 2f,
            midpointPlanet.x,
        )
        assertEquals(
            (planet.positionAtFloat(0).second + planet.positionAtFloat(1).second) / 2f,
            midpointPlanet.y,
        )
        val moonStart = planet.positionOfMoonFloat(planet.moons.single(), 0)
        val moonEnd = planet.positionOfMoonFloat(planet.moons.single(), 1)
        assertEquals((moonStart.first + moonEnd.first) / 2f, midpointMoon.x)
        assertEquals((moonStart.second + moonEnd.second) / 2f, midpointMoon.y)
        assertEquals(Transform(planet.positionAtFloat(1).first, planet.positionAtFloat(1).second), adapter.body("planet")?.transform)
        assertEquals(Transform(moonEnd.first, moonEnd.second), adapter.body("moon")?.transform)
        assertEquals(
            initial.advanceTick().copy(physics = SystemPhysicsSnapshot(stepIndex = 2)),
            result,
        )
    }

    @Test
    fun `dynamic transforms read back and snapshot restore is sorted`() {
        val definitions = listOf(dynamicDefinition("z", -2f), dynamicDefinition("a", 2f))
        val snapshots = listOf(
            dynamicSnapshot("z", -2f, velocityX = 12f, angularVelocity = 3f),
            dynamicSnapshot("a", 2f, velocityX = -6f, velocityY = 3f),
        )
        val initial = SystemState(
            systemId = "sys",
            physics = SystemPhysicsSnapshot(dynamicBodies = snapshots),
        )
        val adapter = SystemPhysicsAdapter(map(), initial, dynamicBodyDefinitions = definitions)

        assertEquals(listOf("a", "z"), adapter.snapshot().dynamicBodies.map { it.entityId })
        assertEquals(Vec2(12f, 0f), adapter.body("z")?.linearVelocity)
        assertEquals(3f, adapter.body("z")?.angularVelocity)

        val result = adapter.advance(initial, initial.advanceTick())

        assertEquals(2L,adapter.executedSubsteps)
        assertEquals(-1.6f, adapter.body("z")?.x ?: Float.NaN, 0.0001f)
        assertEquals(0.1f, adapter.body("z")?.angle ?: Float.NaN, 0.0001f)
        assertEquals(1.8f, adapter.body("a")?.x ?: Float.NaN, 0.0001f)
        assertEquals(0.1f, adapter.body("a")?.y ?: Float.NaN, 0.0001f)
        assertEquals(adapter.snapshot(), result.physics)
        assertEquals(listOf("a", "z"), result.physics.dynamicBodies.map { it.entityId })
    }

    @Test
    fun `physics events translate in canonical order across substeps`() {
        val events = mutableListOf<SystemPhysicsEvent>()
        val definitions = listOf(
            dynamicDefinition("c", 1f),
            dynamicDefinition("a", -1f),
            dynamicDefinition("b", 0f),
        )
        val initial = SystemState(systemId = "sys")
        val adapter = SystemPhysicsAdapter(
            map = map(),
            initialState = initial,
            dynamicBodyDefinitions = definitions,
            eventSink = events::add,
        )

        adapter.advance(initial, initial.advanceTick())

        val impacts = events.map { it.event }.filterIsInstance<Impact>()
        assertEquals(
            listOf("a" to "b", "b" to "c", "a" to "b", "b" to "c"),
            impacts.map { it.firstEntityId to it.secondEntityId },
        )
        assertEquals(listOf(0L, 0L, 0L, 0L), events.map { it.tick })
        assertEquals(listOf(1, 1, 2, 2), events.map { it.substep })
    }

    @Test
    fun `replace state removes stale dynamic and kinematic bodies`() {
        val initial = SystemState(
            systemId = "sys",
            ships = listOf(ship("player", 0), ship("enemy", 10)).associateBy { it.shipId },
            physics = SystemPhysicsSnapshot(listOf(dynamicSnapshot("dynamic", 5f))),
        )
        val adapter = SystemPhysicsAdapter(
            map(),
            initial,
            dynamicBodyDefinitions = listOf(dynamicDefinition("dynamic", 5f)),
        )
        val replacement = SystemState(
            systemId = "sys",
            ships = mapOf("player" to ship("player", 20)),
        )

        adapter.replaceState(replacement)
        adapter.advance(replacement, replacement.advanceTick())

        assertNull(adapter.body("enemy"))
        assertNull(adapter.body("dynamic"))
        assertEquals(20f, adapter.body("player")?.x)
    }

    private fun map(planets: List<Planet> = emptyList()) = StarSystem(
        id = "sys",
        name = "Test",
        galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
        planets = planets,
    )

    private fun ship(id: String, x: Int) = ShipInSpace(
        shipId = id,
        ship = ShipInstance(id = id, templateId = "tpl", name = id),
        coordinates = Coordinates(x, 0),
        controller = ControllerType.PLAYER_MANUAL,
    )

    private fun dynamicDefinition(id: String, x: Float) = BodyDef(
        entityId = id,
        shape = Circle(0.5f),
        type = BodyType.DYNAMIC,
        transform = Transform(x, 0f),
    )

    private fun dynamicSnapshot(
        id: String,
        x: Float,
        velocityX: Float = 0f,
        velocityY: Float = 0f,
        angularVelocity: Float = 0f,
    ) = DynamicPhysicsBodySnapshot(
        entityId = id,
        x = x,
        y = 0f,
        angle = 0f,
        velocityX = velocityX,
        velocityY = velocityY,
        angularVelocity = angularVelocity,
    )
}

class SystemSessionPhysicsIntegrationTest {

    @Test
    fun `no contact ship state is byte identical to FlightEngine baseline`() {
        val initial = SystemState(
            systemId = "sys",
            ships = mapOf(
                "player" to ship(
                    id = "player",
                    x = 10,
                    velocity = Velocity(0.75, -0.5),
                    fractionalAccum = Velocity(0.2, 0.3),
                ),
            ),
        )
        val expected = FlightEngine().tick(initial, map())
        val session = SystemSession(map(), "player", initial)

        session.tick(1)

        assertEquals(
            expected.copy(physics = SystemPhysicsSnapshot(stepIndex = 2)),
            session.state,
        )
        assertEquals(2L, session.physics.executedSubsteps)
    }

    @Test
    fun `kinematic collision constrains pose without changing velocity heading or HP`() {
        val player = ship("player", 0, velocity = Velocity(4.0, 0.0))
        val enemy = ship("enemy", 3)
        val initial = SystemState(
            systemId = "sys",
            ships = listOf(player, enemy).associateBy { it.shipId },
        )
        val session = SystemSession(map(), "player", initial)

        session.tick(1)

        val constrained = session.state.findShip("player")!!
        assertNotEquals(4f, constrained.positionFloat.first)
        assertEquals(2f, constrained.positionFloat.first, 0.001f)
        assertEquals(player.velocity, constrained.velocity)
        assertEquals(player.heading, constrained.heading)
        assertEquals(player.ship.hullHp, constrained.ship.hullHp)
        assertEquals(enemy, session.state.findShip("enemy"))
    }

    @Test
    fun `combat and non combat use the same physics hook`() {
        val initial = SystemState(
            systemId = "sys",
            ships = listOf(
                ship("player", 0, velocity = Velocity(4.0, 0.0)),
                ship("enemy", 3),
            ).associateBy { it.shipId },
        )
        val nonCombat = SystemSession(map(), "player", initial)
        val combat = SystemSession(map(), "player", initial)
        nonCombat.startTurn()
        combat.startCombat("enemy")
        combat.startTurn()

        nonCombat.tick(1)
        combat.tick(1)

        assertEquals(nonCombat.state, combat.state)
        assertEquals(2L,nonCombat.physics.executedSubsteps)
        assertEquals(2L,combat.physics.executedSubsteps)
    }

    @Test
    fun `replace removal and system transition cannot leave stale bodies`() {
        val initial = SystemState(
            systemId = "sys",
            ships = listOf(ship("player", 0), ship("enemy", 10)).associateBy { it.shipId },
        )
        val session = SystemSession(map(), "player", initial)
        val replacement = initial.copy(ships = mapOf("player" to ship("player", 20)))

        session.replaceState(replacement)
        session.tick(1)
        val nextSystem = SystemSession(map(id = "next"), "player", SystemState(systemId = "next"))

        assertNull(session.physics.body("enemy"))
        assertEquals(20f, session.physics.body("player")?.x)
        assertNull(nextSystem.physics.body("player"))
        assertNull(nextSystem.physics.body("enemy"))
    }

    private fun map(id: String = "sys") = StarSystem(
        id = id,
        name = "Test",
        galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
    )

    private fun ship(
        id: String,
        x: Int,
        velocity: Velocity = Velocity.ZERO,
        fractionalAccum: Velocity = Velocity.ZERO,
    ) = ShipInSpace(
        shipId = id,
        ship = ShipInstance(id = id, templateId = "tpl", name = id),
        coordinates = Coordinates(x, 0),
        velocity = velocity,
        fractionalAccum = fractionalAccum,
        controller = if (id == "player") ControllerType.PLAYER_MANUAL else ControllerType.AI_PIRATE,
    )
}
