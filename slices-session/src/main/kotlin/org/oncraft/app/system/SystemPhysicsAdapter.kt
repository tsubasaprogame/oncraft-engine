package org.oncraft.app.system

import org.oncraft.physics.BodyDef
import org.oncraft.physics.BodyType
import org.oncraft.physics.Box
import org.oncraft.physics.Circle
import org.oncraft.physics.PhysicsBody
import org.oncraft.physics.PhysicsEvent
import org.oncraft.physics.PhysicsShape
import org.oncraft.physics.PhysicsWorld
import org.oncraft.physics.Polygon
import org.oncraft.physics.Transform
import org.oncraft.physics.Vec2
import org.oncraft.space.model.Moon
import org.oncraft.space.model.Planet
import org.oncraft.space.model.StarSystem
import org.oncraft.system.state.DynamicPhysicsBodySnapshot
import org.oncraft.system.state.ShipInSpace
import org.oncraft.system.state.SystemPhysicsSnapshot
import org.oncraft.system.state.SystemState
import org.oncraft.system.state.Velocity
import org.oncraft.entity.model.Coordinates

data class SystemPhysicsEvent(
    val tick: Long,
    val substep: Int,
    val event: PhysicsEvent,
)

class SystemPhysicsAdapter(
    private val map: StarSystem,
    initialState: SystemState,
    dynamicBodyDefinitions: List<BodyDef> = emptyList(),
    private val shipShape: (ShipInSpace) -> PhysicsShape = { Circle(DEFAULT_SHIP_RADIUS) },
    private val eventSink: (SystemPhysicsEvent) -> Unit = {},
) {
    private val dynamicDefinitions = sortedMapOf<String, BodyDef>()
    private var world = PhysicsWorld()
    private var replacementPending = false
    private var initialized = false

    var executedSubsteps: Long = 0L
        private set

    init {
        for (definition in dynamicBodyDefinitions) {
            require(definition.type == BodyType.DYNAMIC) { "Body ${definition.entityId} must be dynamic" }
            require(dynamicDefinitions.put(definition.entityId, definition) == null) {
                "Duplicate dynamic physics entity ID: ${definition.entityId}"
            }
        }
        initialized = initialState.physics.initialized ||
            dynamicDefinitions.isNotEmpty() || initialState.physics.dynamicBodies.isNotEmpty()
        reset(
            initialState,
            includeUnsnapshottedDynamics = !initialState.physics.initialized &&
                initialState.physics.dynamicBodies.isEmpty(),
        )
    }

    fun body(entityId: String): PhysicsBody? = world.body(entityId)

    fun collisionRadius(ship: ShipInSpace): Float = shapeRadius(shipShape(ship))

    fun planetColliderRadius(planet: Planet): Float = planet.radius * PLANET_PHYSICS_RADIUS_SCALE

    fun moonColliderRadius(moon: Moon): Float = moon.radius * MOON_PHYSICS_RADIUS_SCALE

    fun snapshot(): SystemPhysicsSnapshot = SystemPhysicsSnapshot(
        dynamicBodies = world.bodies
            .filter { it.type == BodyType.DYNAMIC }
            .map { body ->
                DynamicPhysicsBodySnapshot(
                    entityId = body.entityId,
                    x = body.x,
                    y = body.y,
                    angle = body.angle,
                    velocityX = body.linearVelocity.x,
                    velocityY = body.linearVelocity.y,
                    angularVelocity = body.angularVelocity,
                )
            }
            .sortedBy { it.entityId },
        initialized = initialized,
        stepIndex = world.stepIndex,
    )

    fun replaceState(newState: SystemState) {
        reset(newState, includeUnsnapshottedDynamics = false)
        replacementPending = true
    }

    fun advance(before: SystemState, desired: SystemState): SystemState {
        if (replacementPending) {
            reset(before, includeUnsnapshottedDynamics = false)
            replacementPending = false
        }
        synchronizeKinematics(before)

        repeat(SUBSTEPS_PER_TICK) { index ->
            val substep = index + 1
            for (planet in map.planets.sortedBy { it.id }) {
                world.setKinematicPose(planet.id, celestialPoseAtSubstep(planet.id, before.tick, substep))
                for (moon in planet.moons.sortedBy { it.id }) {
                    world.setKinematicPose(moon.id, celestialPoseAtSubstep(moon.id, before.tick, substep))
                }
            }
            moveShips(before, desired, substep)
            world.step()
            executedSubsteps++
            for (event in world.drainEvents()) {
                eventSink(SystemPhysicsEvent(tick = before.tick, substep = substep, event = event))
            }
        }

        for (shipId in before.ships.keys - desired.ships.keys) {
            world.removeBody(shipId)
        }
        val constrainedShips = desired.ships.mapValues { (shipId, ship) ->
            val desiredPosition = ship.positionFloat
            val actual = requireNotNull(world.body(shipId)).transform
            if (actual.x == desiredPosition.first && actual.y == desiredPosition.second) {
                ship
            } else {
                ship.atPhysicsPosition(actual)
            }
        }
        return desired.copy(ships = constrainedShips, physics = snapshot())
    }

    internal fun celestialPoseAtSubstep(entityId: String, startTick: Long, substep: Int): Transform {
        require(substep in 1..SUBSTEPS_PER_TICK) { "Physics substep must be in 1..$SUBSTEPS_PER_TICK" }
        val start = celestialPose(entityId, startTick)
        val end = celestialPose(entityId, startTick + 1)
        if (substep == SUBSTEPS_PER_TICK) return end
        val fraction = substep.toFloat() / SUBSTEPS_PER_TICK
        return Transform(
            x = start.x + (end.x - start.x) * fraction,
            y = start.y + (end.y - start.y) * fraction,
        )
    }

    private fun reset(state: SystemState, includeUnsnapshottedDynamics: Boolean) {
        world = PhysicsWorld()
        world.restoreStepIndex(state.physics.stepIndex)
        executedSubsteps = state.physics.stepIndex
        addCelestials(state.tick)
        for (ship in state.ships.values.sortedBy { it.shipId }) {
            addShip(ship)
        }
        val snapshots = state.physics.dynamicBodies.sortedBy { it.entityId }
        require(snapshots.map { it.entityId }.distinct().size == snapshots.size) {
            "Duplicate dynamic physics snapshot IDs"
        }
        val snapshotsById = snapshots.associateByTo(sortedMapOf()) { it.entityId }
        val ids = if (includeUnsnapshottedDynamics) {
            (dynamicDefinitions.keys + snapshotsById.keys).toSortedSet()
        } else {
            snapshotsById.keys
        }
        for (entityId in ids) {
            val definition = requireNotNull(dynamicDefinitions[entityId]) {
                "Missing dynamic body definition: $entityId"
            }
            world.addBody(definition)
            snapshotsById[entityId]?.let { snapshot ->
                world.setDynamicState(
                    entityId = entityId,
                    pose = Transform(snapshot.x, snapshot.y, snapshot.angle),
                    linearVelocity = Vec2(snapshot.velocityX, snapshot.velocityY),
                    angularVelocity = snapshot.angularVelocity,
                )
            }
        }
    }

    private fun synchronizeKinematics(state: SystemState) {
        val expectedIds = buildSet {
            state.ships.keys.forEach(::add)
            map.planets.forEach { planet ->
                add(planet.id)
                planet.moons.forEach { add(it.id) }
            }
        }
        val staleIds = world.bodies
            .filter { it.type != BodyType.DYNAMIC && it.entityId !in expectedIds }
            .map { it.entityId }
        staleIds.forEach(world::removeBody)
        addCelestials(state.tick)
        for (ship in state.ships.values.sortedBy { it.shipId }) {
            if (world.body(ship.shipId) == null) addShip(ship)
            world.setKinematicPose(ship.shipId, ship.physicsPose())
        }
    }

    private fun addCelestials(tick: Long) {
        for (planet in map.planets.sortedBy { it.id }) {
            addPlanet(planet, tick)
            for (moon in planet.moons.sortedBy { it.id }) {
                if (world.body(moon.id) == null) {
                    val position = planet.positionOfMoonFloat(moon, tick)
                    world.addBody(
                        BodyDef(
                            entityId = moon.id,
                            shape = Circle(moonColliderRadius(moon)),
                            type = BodyType.KINEMATIC,
                            transform = Transform(position.first, position.second),
                        ),
                    )
                } else {
                    val position = planet.positionOfMoonFloat(moon, tick)
                    world.setKinematicPose(moon.id, Transform(position.first, position.second))
                }
            }
        }
    }

    private fun addPlanet(planet: Planet, tick: Long) {
        val position = planet.positionAtFloat(tick)
        val pose = Transform(position.first, position.second)
        if (world.body(planet.id) == null) {
            world.addBody(
                BodyDef(
                    entityId = planet.id,
                    shape = Circle(planetColliderRadius(planet)),
                    type = BodyType.KINEMATIC,
                    transform = pose,
                ),
            )
        } else {
            world.setKinematicPose(planet.id, pose)
        }
    }

    private fun addShip(ship: ShipInSpace) {
        world.addBody(
            BodyDef(
                entityId = ship.shipId,
                shape = shipShape(ship),
                type = BodyType.KINEMATIC,
                transform = ship.physicsPose(),
            ),
        )
    }

    private fun moveShips(before: SystemState, desired: SystemState, substep: Int) {
        val fraction = substep.toFloat() / SUBSTEPS_PER_TICK
        for (ship in desired.ships.values.sortedBy { it.shipId }) {
            val start = before.ships[ship.shipId]?.physicsPose() ?: ship.physicsPose()
            if (world.body(ship.shipId) == null) addShip(ship.copyAtPose(start))
            val end = ship.physicsPose()
            if (start == end) continue
            val target = if (substep == SUBSTEPS_PER_TICK) {
                end
            } else {
                Transform(
                    x = start.x + (end.x - start.x) * fraction,
                    y = start.y + (end.y - start.y) * fraction,
                    angle = end.angle,
                )
            }
            world.moveKinematic(ship.shipId, target)
        }
    }

    private fun celestialPose(entityId: String, tick: Long): Transform {
        map.findPlanet(entityId)?.let { planet ->
            val position = planet.positionAtFloat(tick)
            return Transform(position.first, position.second)
        }
        for (planet in map.planets) {
            val moon = planet.findMoon(entityId) ?: continue
            val position = planet.positionOfMoonFloat(moon, tick)
            return Transform(position.first, position.second)
        }
        error("Unknown celestial body: $entityId")
    }

    private fun ShipInSpace.physicsPose(): Transform {
        val position = positionFloat
        return Transform(position.first, position.second, heading.toFloat())
    }

    private fun ShipInSpace.copyAtPose(pose: Transform): ShipInSpace = atPhysicsPosition(pose)

    private fun ShipInSpace.atPhysicsPosition(pose: Transform): ShipInSpace {
        val x = pose.x.toInt()
        val y = pose.y.toInt()
        return copy(
            coordinates = Coordinates(x, y),
            fractionalAccum = Velocity((pose.x - x).toDouble(), (pose.y - y).toDouble()),
        )
    }

    private fun shapeRadius(shape: PhysicsShape): Float = when (shape) {
        is Circle -> shape.radius
        is Box -> kotlin.math.sqrt(
            (shape.halfWidth * shape.halfWidth + shape.halfHeight * shape.halfHeight).toDouble(),
        ).toFloat()
        is Polygon -> shape.vertices.maxOf { vertex ->
            kotlin.math.sqrt((vertex.x * vertex.x + vertex.y * vertex.y).toDouble()).toFloat()
        }
    }

    private companion object {
        const val SUBSTEPS_PER_TICK = 2
        const val DEFAULT_SHIP_RADIUS = 0.5f
        const val PLANET_PHYSICS_RADIUS_SCALE = 0.52f
        const val MOON_PHYSICS_RADIUS_SCALE = 1.2f
    }
}
