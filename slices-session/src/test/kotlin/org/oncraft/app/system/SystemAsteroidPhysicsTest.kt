package org.oncraft.app.system

import org.oncraft.combat.model.Shot
import org.oncraft.entity.model.Coordinates
import org.oncraft.physics.BodyDef
import org.oncraft.physics.BodyDestroyed
import org.oncraft.physics.BodyType
import org.oncraft.physics.Circle
import org.oncraft.physics.CollisionFilter
import org.oncraft.physics.FragmentSpawned
import org.oncraft.physics.Impact
import org.oncraft.physics.PhysicsMaterial
import org.oncraft.physics.Transform
import org.oncraft.physics.Vec2
import org.oncraft.replay.model.CommandKind
import org.oncraft.ship.model.ShipInstance
import org.oncraft.space.model.AsteroidField
import org.oncraft.space.model.GalaxyCoordinates
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.ControllerType
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SystemAsteroidPhysicsTest {

    @Test
    fun `default asteroid recipe has stable ids shapes and real dynamic bodies after reload`() {
        val field = AsteroidField(id = "field", center = Coordinates(100, 200), radius = 30)
        val initial = SystemState(systemId = "sys")
        val first = SystemSession(map(field), "player", initial)

        val original = AsteroidPhysicsRecipe.bodiesFor(field)
        val loaded = SystemSession(map(field), "player", first.state)

        assertEquals(original, AsteroidPhysicsRecipe.bodiesFor(field))
        assertEquals(original.map { it.entityId }.sorted(), original.map { it.entityId })
        assertTrue(original.all { it.type == BodyType.DYNAMIC })
        for (definition in original) {
            val body = assertNotNull(loaded.physics.body(definition.entityId))
            assertEquals(definition.shape, body.shape)
            assertEquals(definition.transform, body.transform)
            assertEquals(BodyType.DYNAMIC, body.type)
        }
    }

    @Test
    fun `explicit asteroid specs are preserved in stable id order`() {
        val field = AsteroidField(id = "field", center = Coordinates(0, 0))
        val z = BodyDef("z", Circle(3f), transform = Transform(3f, 0f))
        val a = BodyDef("a", Circle(1f), transform = Transform(1f, 0f))

        val bodies = AsteroidPhysicsRecipe.bodiesFor(field, explicitSpecs = listOf(z, a))

        assertEquals(listOf(a, z), bodies)
    }

    @Test
    fun `asteroid field participates in collisions without domain destruction`() {
        val field = AsteroidField(id = "field", center = Coordinates(20, 20), radius = 20)
        val asteroid = AsteroidPhysicsRecipe.bodiesFor(field).first()
        val events = mutableListOf<SystemPhysicsEvent>()
        val initial = SystemState(
            systemId = "sys",
            ships = mapOf("player" to shipAt("player", asteroid.transform)),
        )
        val session = SystemSession(
            map = map(field),
            playerShipId = "player",
            initialState = initial,
            physicsEventSink = events::add,
        )

        session.tick(1)

        assertTrue(events.map { it.event }.filterIsInstance<Impact>().any {
            it.firstEntityId == "player" || it.secondEntityId == "player"
        })
        assertNotNull(session.physics.body(asteroid.entityId))
    }

    @Test
    fun `confirmed hit applies explicit knockback to dynamic target at step boundary`() {
        val target = BodyDef("target", Circle(1f), transform = Transform(3f, 4f))
        val initial = SystemState(systemId = "sys")
        val adapter = SystemPhysicsAdapter(map(), initial, dynamicBodyDefinitions = listOf(target))
        val hit = Shot(
            shooterId = "shooter",
            targetId = "target",
            damage = 0,
            fromX = 0f,
            fromY = 0f,
            toX = 3f,
            toY = 4f,
            knockback = 5f,
        )

        adapter.applyWeaponHit(hit)
        assertEquals(Vec2(0f, 0f), adapter.body("target")?.linearVelocity)
        adapter.advance(initial, initial.advanceTick())

        val velocity = assertNotNull(adapter.body("target")).linearVelocity
        assertTrue(velocity.x > 0f && velocity.y > 0f)
        assertEquals(0.75f, velocity.x / velocity.y, 0.0001f)
    }

    @Test
    fun `zero default knockback never infers impulse from damage`() {
        val target = BodyDef("target", Circle(1f), transform = Transform(3f, 4f))
        val initial = SystemState(systemId = "sys")
        val adapter = SystemPhysicsAdapter(map(), initial, dynamicBodyDefinitions = listOf(target))

        adapter.applyWeaponHit(
            Shot(
                shooterId = "shooter",
                targetId = "target",
                damage = 10_000,
                fromX = 0f,
                fromY = 0f,
                toX = 3f,
                toY = 4f,
            ),
        )
        adapter.advance(initial, initial.advanceTick())

        assertEquals(Vec2(0f, 0f), adapter.body("target")?.linearVelocity)
    }

    @Test
    fun `kinematic player is immune to weapon knockback`() {
        val player = shipAt("player", Transform(3f, 4f))
        val initial = SystemState(systemId = "sys", ships = mapOf("player" to player))
        val adapter = SystemPhysicsAdapter(map(), initial)

        adapter.applyWeaponHit(
            Shot(
                shooterId = "shooter",
                targetId = "player",
                damage = 1,
                fromX = 0f,
                fromY = 0f,
                toX = 3f,
                toY = 4f,
                knockback = 500f,
            ),
        )
        adapter.advance(initial, initial.advanceTick())

        assertEquals(Vec2(0f, 0f), adapter.body("player")?.linearVelocity)
        assertEquals(player.positionFloat, initial.findShip("player")?.positionFloat)
    }

    @Test
    fun `domain destruction removes source and spawns ordered recipe fragments at boundary`() {
        val source = BodyDef(
            entityId = "source",
            shape = Circle(2f),
            transform = Transform(10f, 20f),
            material = PhysicsMaterial(density = 2f, friction = 0.25f, restitution = 0.1f),
            filter = CollisionFilter(categoryBits = 2, maskBits = 6),
        )
        val recipe = PhysicsFragmentRecipe(
            sourceEntityId = source.entityId,
            fragments = listOf(
                PhysicsFragment(
                    BodyDef(
                        "fragment-z",
                        Circle(0.75f),
                        transform = Transform(11f, 20f),
                        material = source.material,
                        filter = source.filter,
                    ),
                    linearVelocity = Vec2(2f, -1f),
                    angularVelocity = 0.5f,
                ),
                PhysicsFragment(
                    BodyDef(
                        "fragment-a",
                        Circle(0.5f),
                        transform = Transform(9f, 20f),
                        material = source.material,
                        filter = source.filter,
                    ),
                    linearVelocity = Vec2(-2f, 1f),
                    angularVelocity = -0.5f,
                ),
            ),
        )
        val events = mutableListOf<SystemPhysicsEvent>()
        val initial = SystemState(systemId = "sys")
        val adapter = SystemPhysicsAdapter(
            map(),
            initial,
            dynamicBodyDefinitions = listOf(source),
            fragmentRecipes = listOf(recipe),
            eventSink = events::add,
        )

        adapter.destroyWithFragments(recipe)
        assertNotNull(adapter.body("source"))
        assertNull(adapter.body("fragment-a"))
        adapter.advance(initial, initial.advanceTick())

        assertNull(adapter.body("source"))
        assertEquals(listOf("fragment-a", "fragment-z"), adapter.snapshot().dynamicBodies.map { it.entityId })
        assertEquals(
            listOf("source", "fragment-a", "fragment-z"),
            events.map { it.event }.map {
                when (it) {
                    is BodyDestroyed -> it.entityId
                    is FragmentSpawned -> it.entityId
                    else -> "unexpected"
                }
            },
        )
        for (fragment in recipe.fragments) {
            val body = assertNotNull(adapter.body(fragment.definition.entityId))
            assertEquals(fragment.definition.shape, body.shape)
            assertEquals(fragment.definition.material, body.material)
            assertEquals(fragment.definition.filter, body.filter)
            assertEquals(fragment.linearVelocity, body.linearVelocity)
            assertEquals(fragment.angularVelocity, body.angularVelocity)
        }
    }

    @Test
    fun `destruction command and deterministic fragments replay identically`() {
        val field = AsteroidField(id = "field", center = Coordinates(40, 40), radius = 20)
        val sourceId = AsteroidPhysicsRecipe.bodiesFor(field).first().entityId
        val initial = SystemState(systemId = "sys")
        val live = SystemSession(map(field), "player", initial)
        live.tick(1)

        assertTrue(live.destroyAsteroid(sourceId))
        live.tick(2)
        val replayed = SystemSession(map(field), "player", initial)
        val result = replayed.replayCommands(live.commandLog.snapshot(), targetTick = live.state.tick)

        assertEquals(0, result.skipped)
        assertEquals(live.state, replayed.state)
        assertNull(replayed.physics.body(sourceId))
        assertEquals(
            live.physics.snapshot().dynamicBodies.map { it.entityId },
            replayed.physics.snapshot().dynamicBodies.map { it.entityId },
        )
        assertTrue(live.physics.snapshot().dynamicBodies.size > initial.physics.dynamicBodies.size)
    }

    @Test
    fun `moved asteroid destruction rebases deterministic fragments and save replay`() {
        val field = AsteroidField(id = "field", center = Coordinates(40, 40), radius = 20)
        val source = AsteroidPhysicsRecipe.bodiesFor(field).first()
        val initial = SystemState(systemId = "sys")
        val live = SystemSession(map(field), "player", initial)
        live.physics.applyWeaponHit(
            Shot(
                shooterId = "shooter",
                targetId = source.entityId,
                damage = 0,
                fromX = source.transform.x + 10f,
                fromY = source.transform.y,
                toX = source.transform.x,
                toY = source.transform.y,
                knockback = 600f,
            ),
        )
        live.tick(1)
        val savedState = live.state
        val movedTransform = assertNotNull(live.physics.body(source.entityId)).transform
        assertTrue(movedTransform.x < source.transform.x - 1f)
        val expected = AsteroidPhysicsRecipe.fragmentsFor(source.copy(transform = movedTransform))

        assertTrue(live.destroyAsteroid(source.entityId))
        live.tick(1)
        val replayed = SystemSession(map(field), "player", savedState)
        val result = replayed.replayCommands(live.commandLog.snapshot(), targetTick = live.state.tick)

        assertEquals(0, result.skipped)
        assertEquals(live.state, replayed.state)
        for (fragment in expected.fragments) {
            val body = assertNotNull(live.physics.body(fragment.definition.entityId))
            assertEquals(fragment.definition.shape, body.shape)
            assertEquals(fragment.definition.material, body.material)
            assertEquals(fragment.definition.filter, body.filter)
            assertEquals(fragment.linearVelocity, body.linearVelocity)
            assertEquals(fragment.angularVelocity, body.angularVelocity)
            assertEquals(fragment.definition.transform.x + fragment.linearVelocity.x / 30f, body.x, 0.0001f)
            assertEquals(fragment.definition.transform.y + fragment.linearVelocity.y / 30f, body.y, 0.0001f)
            assertEquals(fragment.definition.transform.angle + fragment.angularVelocity / 30f, body.angle, 0.0001f)
        }
    }

    @Test
    fun `same tick destruction is idempotent across replace state`() {
        val field = AsteroidField(id = "field", center = Coordinates(40, 40), radius = 20)
        val sourceId = AsteroidPhysicsRecipe.bodiesFor(field).first().entityId
        val events = mutableListOf<SystemPhysicsEvent>()
        val session = SystemSession(
            map = map(field),
            playerShipId = "player",
            initialState = SystemState(systemId = "sys"),
            physicsEventSink = events::add,
        )

        assertTrue(session.destroyAsteroid(sourceId))
        session.replaceState(session.state)
        assertTrue(!session.destroyAsteroid(sourceId))
        assertEquals(1, session.commandLog.snapshot().count { it.kind == CommandKind.ASTEROID_DESTROY })
        session.tick(1)

        val physicalEvents = events.map { it.event }
        assertEquals(1, physicalEvents.filterIsInstance<BodyDestroyed>().count { it.entityId == sourceId })
        assertEquals(
            listOf("$sourceId:fragment:0", "$sourceId:fragment:1", "$sourceId:fragment:2"),
            physicalEvents.filterIsInstance<FragmentSpawned>().map { it.entityId },
        )
        assertEquals(1, session.commandLog.snapshot().count { it.kind == CommandKind.ASTEROID_DESTROY })
    }

    private fun map(vararg fields: AsteroidField) = StarSystem(
        id = "sys",
        name = "Test",
        galaxyCoordinates = GalaxyCoordinates(0.0, 0.0),
        asteroidFields = fields.toList(),
    )

    private fun shipAt(id: String, pose: Transform): ShipInSpace {
        val x = pose.x.toInt()
        val y = pose.y.toInt()
        return ShipInSpace(
            shipId = id,
            ship = ShipInstance(id = id, templateId = "tpl", name = id),
            coordinates = Coordinates(x, y),
            fractionalAccum = Velocity((pose.x - x).toDouble(), (pose.y - y).toDouble()),
            controller = ControllerType.PLAYER_MANUAL,
        )
    }
}
