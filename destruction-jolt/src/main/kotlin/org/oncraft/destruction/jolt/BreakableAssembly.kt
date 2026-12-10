package org.oncraft.destruction.jolt

import org.oncraft.destruction.DamageRules
import org.oncraft.destruction.DamageType
import org.oncraft.destruction.DestructionState
import org.oncraft.destruction.Impact
import org.oncraft.destruction.ImpactResult
import org.oncraft.destruction.PartId
import org.oncraft.destruction.Vector3
import org.oncraft.physics.jolt.BodyId
import org.oncraft.physics.jolt.ConstraintId
import org.oncraft.physics.jolt.JoltBodyDef
import org.oncraft.physics.jolt.JoltBodyType
import org.oncraft.physics.jolt.JoltPhysicsWorld
import org.oncraft.physics.jolt.PhysicsTransform3
import org.oncraft.physics.jolt.Vec3

/**
 * Minimal breakable-parts vertical slice on top of Jolt.
 *
 * The assembly creates one dynamic body per [org.oncraft.destruction.PartDefinition] and one
 * [JoltPhysicsWorld.createFixedConstraint] per non-root part. The root part is the chassis.
 * Core [DestructionState] owns health, detach flags and the deformation proxy; this class only
 * bridges bodies, constraints and impacts.
 *
 * Detach lifecycle: when the core state detaches a part, the fixed constraint that held it to
 * its parent is removed immediately and the body is left in the world, free to fly. The body is
 * not destroyed, so its transform can still be rendered (or its velocity read). [reset] tears
 * down every body and constraint, resets the core state and rebuilds the assembly at the same
 * origin.
 *
 * **Threading:** not thread-safe. Use the same thread that advances [JoltPhysicsWorld].
 */
class BreakableAssembly(
    val world: JoltPhysicsWorld,
    val spec: BreakableAssemblySpec,
    val rules: DamageRules = DamageRules(),
) : AutoCloseable {
    val state: DestructionState = DestructionState(spec.assembly, rules)

    val definition: org.oncraft.destruction.AssemblyDefinition
        get() = spec.assembly

    private val graph = state.graph
    private val bodies = LinkedHashMap<PartId, BodyId>()
    private val partByBody = HashMap<BodyId, PartId>()
    private val constraints = LinkedHashMap<PartId, ConstraintId>()
    private val masses = LinkedHashMap<PartId, Float>()

    private var placement = spec.origin
    private var closed = false

    init {
        build()
    }

    val isClosed: Boolean
        get() = closed

    /** Number of live part bodies. */
    val bodyCount: Int
        get() = bodies.size

    /** Number of live fixed constraints. */
    val constraintCount: Int
        get() = constraints.size

    fun bodyOf(part: PartId): BodyId {
        requireOpen()
        return bodies[part] ?: throw IllegalArgumentException("Unknown part id: ${part.name}")
    }

    fun constraintOf(part: PartId): ConstraintId? {
        requireOpen()
        return constraints[part]
    }

    fun transformOf(part: PartId): PhysicsTransform3 {
        requireOpen()
        return world.transform(bodyOf(part))
    }

    /**
     * Applies [impact] to [target] and removes constraints for every part the core model
     * detached, including cascade-detached descendants.
     */
    fun applyImpact(target: PartId, impact: Impact): ImpactResult {
        requireOpen()
        val result = state.applyImpact(target, impact)
        releaseDetached(result.detachedParts)
        return result
    }

    /** Applies an impact to the nearest attached part when [Impact.point] is present. */
    fun applyImpact(impact: Impact): ImpactResult {
        requireOpen()
        val result = state.applyImpact(impact)
        releaseDetached(result.detachedParts)
        return result
    }

    /**
     * Applies a physical impulse to [part] and feeds the equivalent energy
     * (`impulse^2 / (2 * mass)`) into the core damage model. This is the explicit test hook for
     * detaching a part without waiting for a collision.
     */
    fun applyImpulse(
        part: PartId,
        impulse: Vec3,
        worldPoint: Vec3? = null,
        type: DamageType = DamageType.IMPACT,
    ): ImpactResult {
        requireOpen()
        val body = bodyOf(part)
        world.applyImpulse(body, impulse, worldPoint)
        val mass = masses.getValue(part)
        val magnitude = impulse.length()
        val energy = magnitude * magnitude / (2f * mass)
        val point = (worldPoint ?: world.transform(body).position).toVector3()
        val normal = if (impulse.isZero()) null else (-impulse.normalized()).toVector3()
        return applyImpact(
            part,
            Impact(
                energy = energy,
                type = type,
                point = point,
                normal = normal,
                impulse = magnitude,
                source = "explicit-impulse",
            ),
        )
    }

    /**
     * Converts Jolt contact BEGIN events into core impacts.
     *
     * Energy is `0.5 * mass * relativeSpeed^2 * impactEnergyScale`; internal contacts between two
     * parts of this assembly are ignored, and contacts below [BreakableAssemblySpec.minimumImpactEnergy]
     * are dropped. Jolt 8 does not expose contact impulse through the public manifold, so relative
     * speed is the honest proxy. See `docs/DESTRUCTION.md`.
     */
    fun processContacts(): List<ImpactResult> {
        requireOpen()
        val results = ArrayList<ImpactResult>()
        for (event in world.drainContactEvents()) {
            if (event.type != org.oncraft.physics.jolt.JoltContactType.BEGIN) continue
            val firstPart = partByBody[event.first]
            val secondPart = partByBody[event.second]
            if (firstPart != null && secondPart != null) continue
            val part = firstPart ?: secondPart ?: continue
            if (state.isDetached(part)) continue
            val speed = event.relativeSpeed ?: continue
            val energy = 0.5f * masses.getValue(part) * speed * speed * spec.impactEnergyScale
            if (energy < spec.minimumImpactEnergy) continue
            results += applyImpact(
                part,
                Impact(
                    energy = energy,
                    type = DamageType.COLLISION,
                    source = "jolt-contact",
                ),
            )
        }
        return results
    }

    /**
     * Tears down bodies and constraints, resets health/detach/deformation and rebuilds at
     * [origin] (or the current placement when `null`). Returns the fresh visual snapshot.
     */
    fun reset(origin: Vec3? = null): AssemblyVisualSnapshot {
        requireOpen()
        if (origin != null) {
            placement = origin
        }
        teardownBodies()
        state.reset()
        build()
        return visualSnapshot()
    }

    fun visualSnapshot(): AssemblyVisualSnapshot {
        requireOpen()
        val parts = graph.orderedParts
            .map { part ->
                val body = bodies.getValue(part.id)
                val transform = world.transform(body)
                val deformation = state.deformationOf(part.id)
                val limit = part.deformationLimit
                val ratio = if (limit > 0f) {
                    (deformation.length() / limit).coerceIn(0f, 1f)
                } else {
                    0f
                }
                PartVisualSnapshot(
                    partId = part.id,
                    body = body,
                    position = transform.position,
                    rotation = transform.rotation,
                    health = state.healthOf(part.id),
                    maxHealth = part.maxHealth,
                    detached = state.isDetached(part.id),
                    deformation = deformation,
                    proxyScale = Vec3(
                        1f - 0.12f * ratio,
                        1f - 0.04f * ratio,
                        1f + 0.08f * ratio,
                    ),
                    proxyOffset = Vec3(deformation.x, deformation.y, deformation.z),
                )
            }
            .sortedBy { it.partId.name }
        return AssemblyVisualSnapshot(
            assemblyId = definition.id,
            destroyed = state.isDestroyed,
            constraintCount = constraints.size,
            parts = parts,
        )
    }

    override fun close() {
        if (closed) return
        closed = true
        if (!world.isClosed) {
            teardownBodies()
        }
    }

    private fun build() {
        check(!closed) { "BreakableAssembly is closed" }
        check(bodies.isEmpty() && constraints.isEmpty()) {
            "BreakableAssembly was not torn down before rebuild"
        }
        try {
            for (part in graph.orderedParts) {
                val partSpec = spec.parts.getValue(part.id)
                val mass = spec.massFor(part)
                val position = placement + part.position.toJolt()
                val body = world.createBody(
                    JoltBodyDef(
                        shape = partSpec.shape,
                        type = JoltBodyType.DYNAMIC,
                        transform = PhysicsTransform3(position),
                        mass = mass,
                        linearDamping = 0.02f,
                        angularDamping = 0.05f,
                    ),
                )
                bodies[part.id] = body
                partByBody[body] = part.id
                masses[part.id] = mass
            }
            for (part in graph.orderedParts) {
                val parentId = graph.parentOf(part.id) ?: continue
                val pivot = placement + part.position.toJolt()
                val constraint = world.createFixedConstraint(
                    bodies.getValue(parentId),
                    bodies.getValue(part.id),
                    pivot,
                )
                constraints[part.id] = constraint
            }
        } catch (error: Throwable) {
            teardownBodies()
            throw error
        }
    }

    private fun teardownBodies() {
        for (part in graph.orderedParts) {
            val constraint = constraints.remove(part.id) ?: continue
            if (world.isConstraintAlive(constraint)) {
                world.removeConstraint(constraint)
            }
        }
        for (part in graph.orderedParts) {
            val body = bodies.remove(part.id) ?: continue
            if (world.isAlive(body)) {
                world.destroyBody(body)
            }
        }
        partByBody.clear()
        masses.clear()
    }

    private fun releaseDetached(parts: List<PartId>) {
        for (part in parts) {
            val constraint = constraints.remove(part) ?: continue
            if (world.isConstraintAlive(constraint)) {
                world.removeConstraint(constraint)
            }
        }
    }

    private fun requireOpen() {
        check(!closed) { "BreakableAssembly is closed" }
        check(!world.isClosed) { "JoltPhysicsWorld is closed" }
    }
}

private fun Vector3.toJolt(): Vec3 = Vec3(x, y, z)

private fun Vec3.toVector3(): Vector3 = Vector3(x, y, z)
