package org.oncraft.physics.jolt

import com.github.stephengold.joltjni.AllHitCastRayCollector
import com.github.stephengold.joltjni.BodyCreationSettings
import com.github.stephengold.joltjni.BodyInterface
import com.github.stephengold.joltjni.BodyLockRead
import com.github.stephengold.joltjni.BoxShape
import com.github.stephengold.joltjni.BroadPhaseLayerInterfaceTable
import com.github.stephengold.joltjni.CapsuleShape
import com.github.stephengold.joltjni.ConvexHullShapeSettings
import com.github.stephengold.joltjni.CustomContactListener
import com.github.stephengold.joltjni.JobSystemSingleThreaded
import com.github.stephengold.joltjni.Jolt
import com.github.stephengold.joltjni.JoltPhysicsObject
import com.github.stephengold.joltjni.ObjectLayerPairFilterTable
import com.github.stephengold.joltjni.ObjectVsBroadPhaseLayerFilterTable
import com.github.stephengold.joltjni.PhysicsSystem
import com.github.stephengold.joltjni.PlaneShape
import com.github.stephengold.joltjni.RRayCast
import com.github.stephengold.joltjni.RVec3
import com.github.stephengold.joltjni.RayCastSettings
import com.github.stephengold.joltjni.SphereShape
import com.github.stephengold.joltjni.SubShapeIdPair
import com.github.stephengold.joltjni.TempAllocatorMalloc
import com.github.stephengold.joltjni.enumerate.EActivation
import com.github.stephengold.joltjni.enumerate.EMotionQuality
import com.github.stephengold.joltjni.enumerate.EMotionType
import com.github.stephengold.joltjni.readonly.ConstShape
import java.util.ArrayDeque

/**
 * Opt-in, single-threaded 3D physics world backed by Jolt Physics.
 *
 * The world owns a Jolt [PhysicsSystem], a single-worker job system and all native shapes it
 * creates. It is not thread-safe; call it from the same thread that advances the simulation.
 * Use [step] with a frame delta to get fixed-step accumulation and an interpolation alpha, or
 * [stepFixed] to advance exactly one fixed tick.
 *
 * Jolt is deterministic for the same binary, platform, build type and worker count. This world
 * deliberately uses [JobSystemSingleThreaded] so two worlds with the same creation order and
 * inputs produce identical results on the same machine. Cross-platform bit-exactness is not
 * promised by Jolt; see `docs/PHYSICS-JOLT.md`.
 */
class JoltPhysicsWorld(
    val config: JoltPhysicsConfig = JoltPhysicsConfig(),
) : AutoCloseable {
    /** Runtime availability captured during construction. */
    val availability: JoltAvailability = JoltRuntime.ensureLoaded().also { result ->
        if (!result.available) {
            throw JoltUnavailableException(
                "Jolt Physics is unavailable: ${result.reason ?: "unknown reason"}",
            )
        }
    }

    private val system = PhysicsSystem()
    private val tempAllocator = TempAllocatorMalloc()
    private val jobSystem = JobSystemSingleThreaded(Jolt.cMaxPhysicsJobs)
    private val broadPhaseLayerMap =
        BroadPhaseLayerInterfaceTable(config.maxCollisionFilterSlots, 1)
    private val objectPairFilter = ObjectLayerPairFilterTable(config.maxCollisionFilterSlots)
    private val contactListener = WorldContactListener()

    private val objectVsBroadPhaseFilter: ObjectVsBroadPhaseLayerFilterTable
    private val bodyInterface: BodyInterface

    private val slots = ArrayList<Slot>()
    private val freeSlots = ArrayDeque<Int>()
    private val nativeToSlot = HashMap<Int, Int>()
    private val filterSlots = LinkedHashMap<FilterKey, Int>()
    private val contactEvents = ArrayList<JoltContactEvent>()
    private val activeContacts = HashMap<Long, Pair<BodyId, BodyId>>()

    private var accumulator = 0.0
    private var gravityValue = config.gravity
    private var closed = false
    private var liveBodyCount = 0

    /** Number of completed fixed simulation steps. */
    var tickCount: Long = 0L
        private set

    val isClosed: Boolean
        get() = closed

    val bodyCount: Int
        get() = liveBodyCount

    val fixedStepSeconds: Float
        get() = config.fixedStepSeconds

    /** The current gravity, in metres per second squared. */
    var gravity: Vec3
        get() = gravityValue
        set(value) {
            ensureOpen()
            system.setGravity(value.toJoltVec3())
            gravityValue = value
        }

    init {
        for (layer in 0 until config.maxCollisionFilterSlots) {
            broadPhaseLayerMap.mapObjectToBroadPhaseLayer(layer, 0)
        }
        // ObjectVsBroadPhaseLayerFilterTable snapshots the object-layer pair filter, so build it
        // while every pair is enabled, then disable the unused pairs. The live pair filter is
        // still consulted by Jolt on every body pair, which is what makes per-filter masks work.
        for (first in 0 until config.maxCollisionFilterSlots) {
            for (second in first until config.maxCollisionFilterSlots) {
                objectPairFilter.enableCollision(first, second)
            }
        }
        objectVsBroadPhaseFilter = ObjectVsBroadPhaseLayerFilterTable(
            broadPhaseLayerMap,
            1,
            objectPairFilter,
            config.maxCollisionFilterSlots,
        )
        for (first in 0 until config.maxCollisionFilterSlots) {
            for (second in first until config.maxCollisionFilterSlots) {
                objectPairFilter.disableCollision(first, second)
            }
        }

        system.init(
            config.maxBodies,
            0,
            config.maxBodyPairs,
            config.maxContactConstraints,
            broadPhaseLayerMap,
            objectVsBroadPhaseFilter,
            objectPairFilter,
        )
        system.setGravity(config.gravity.toJoltVec3())
        system.setContactListener(contactListener)
        bodyInterface = system.getBodyInterface()
    }

    /** Creates a body and returns its stable handle. */
    fun createBody(definition: JoltBodyDef): BodyId {
        ensureOpen()
        val filterSlot = filterSlotFor(definition.filter)
        val nativeShape = createShape(definition.shape)
        var creationSettings: BodyCreationSettings? = null
        try {
            val position = definition.transform.position.toJoltRVec3()
            val rotation = definition.transform.rotation.toJoltQuat()
            creationSettings = BodyCreationSettings(
                nativeShape.shape,
                position,
                rotation,
                definition.type.toMotionType(),
                filterSlot,
            ).apply {
                setFriction(definition.material.friction)
                setRestitution(definition.material.restitution)
                setLinearDamping(definition.linearDamping)
                setAngularDamping(definition.angularDamping)
                setAllowSleeping(definition.allowSleeping && config.allowSleeping)
                setCollideKinematicVsNonDynamic(true)
                if (definition.ccd) {
                    setMotionQuality(EMotionQuality.LinearCast)
                }
            }

            val activation = if (definition.type == JoltBodyType.DYNAMIC) {
                EActivation.Activate
            } else {
                EActivation.DontActivate
            }
            val nativeId = bodyInterface.createAndAddBody(creationSettings, activation)
            check(nativeId != Jolt.cInvalidBodyId) {
                "Jolt refused to create a body for shape ${definition.shape}"
            }

            val index = if (freeSlots.isEmpty()) {
                slots.add(Slot())
                slots.lastIndex
            } else {
                freeSlots.removeFirst()
            }
            val slot = slots[index]
            slot.alive = true
            slot.nativeId = nativeId
            slot.type = definition.type
            slot.filter = definition.filter
            slot.shape = nativeShape.owner
            nativeToSlot[nativeId] = index
            liveBodyCount++
            return BodyId(index, slot.generation)
        } catch (error: Throwable) {
            nativeShape.owner.close()
            throw error
        } finally {
            creationSettings?.close()
        }
    }

    /** Destroys a body immediately. Destroying an already destroyed handle is rejected. */
    fun destroyBody(id: BodyId) {
        val slot = requireSlot(id)
        val nativeId = slot.nativeId
        nativeToSlot.remove(nativeId)
        try {
            bodyInterface.destroyBody(nativeId)
        } finally {
            slot.alive = false
            slot.nativeId = 0
            slot.generation = (slot.generation + 1) and Int.MAX_VALUE
            slot.shape?.let { shape ->
                runCatching { shape.close() }
            }
            slot.shape = null
            freeSlots.addLast(id.index)
            liveBodyCount--
            removeActiveContacts(nativeId)
        }
    }

    fun isAlive(id: BodyId): Boolean {
        ensureOpen()
        return id.index in slots.indices &&
            slots[id.index].alive &&
            slots[id.index].generation == id.generation
    }

    fun bodyType(id: BodyId): JoltBodyType = requireSlot(id).type

    fun transform(id: BodyId): PhysicsTransform3 {
        val nativeId = requireSlot(id).nativeId
        val position = bodyInterface.getPosition(nativeId)
        val rotation = bodyInterface.getRotation(nativeId)
        return PhysicsTransform3(
            position = Vec3(position.xx().toFloat(), position.yy().toFloat(), position.zz().toFloat()),
            rotation = Quat(rotation.x, rotation.y, rotation.z, rotation.w),
        )
    }

    fun setTransform(id: BodyId, transform: PhysicsTransform3) {
        val slot = requireSlot(id)
        val activation = if (slot.type == JoltBodyType.STATIC) {
            EActivation.DontActivate
        } else {
            EActivation.Activate
        }
        bodyInterface.setPositionAndRotation(
            slot.nativeId,
            transform.position.toJoltRVec3(),
            transform.rotation.toJoltQuat(),
            activation,
        )
    }

    fun linearVelocity(id: BodyId): Vec3 {
        val velocity = bodyInterface.getLinearVelocity(requireSlot(id).nativeId)
        return Vec3(velocity.x, velocity.y, velocity.z)
    }

    fun setLinearVelocity(id: BodyId, velocity: Vec3) {
        val slot = requireSlot(id)
        require(slot.type != JoltBodyType.STATIC) { "Cannot set linear velocity on a static body" }
        bodyInterface.setLinearVelocity(slot.nativeId, velocity.toJoltVec3())
    }

    fun angularVelocity(id: BodyId): Vec3 {
        val velocity = bodyInterface.getAngularVelocity(requireSlot(id).nativeId)
        return Vec3(velocity.x, velocity.y, velocity.z)
    }

    fun setAngularVelocity(id: BodyId, velocity: Vec3) {
        val slot = requireSlot(id)
        require(slot.type != JoltBodyType.STATIC) { "Cannot set angular velocity on a static body" }
        bodyInterface.setAngularVelocity(slot.nativeId, velocity.toJoltVec3())
    }

    /** Applies an instantaneous impulse. The optional point is in world space. */
    fun applyImpulse(id: BodyId, impulse: Vec3, worldPoint: Vec3? = null) {
        val slot = requireSlot(id)
        require(slot.type == JoltBodyType.DYNAMIC) { "Impulses can only be applied to dynamic bodies" }
        if (worldPoint == null) {
            bodyInterface.addImpulse(slot.nativeId, impulse.toJoltVec3())
        } else {
            bodyInterface.addImpulse(
                slot.nativeId,
                impulse.toJoltVec3(),
                worldPoint.toJoltRVec3(),
            )
        }
    }

    /** Applies a force for the next simulation step. The optional point is in world space. */
    fun applyForce(id: BodyId, force: Vec3, worldPoint: Vec3? = null) {
        val slot = requireSlot(id)
        require(slot.type == JoltBodyType.DYNAMIC) { "Forces can only be applied to dynamic bodies" }
        if (worldPoint == null) {
            bodyInterface.addForce(slot.nativeId, force.toJoltVec3())
        } else {
            bodyInterface.addForce(
                slot.nativeId,
                force.toJoltVec3(),
                worldPoint.toJoltRVec3(),
            )
        }
    }

    fun activate(id: BodyId) {
        val slot = requireSlot(id)
        require(slot.type == JoltBodyType.DYNAMIC) { "Only dynamic bodies can be activated" }
        bodyInterface.activateBody(slot.nativeId)
    }

    fun sleep(id: BodyId) {
        val slot = requireSlot(id)
        require(slot.type == JoltBodyType.DYNAMIC) { "Only dynamic bodies can be put to sleep" }
        bodyInterface.deactivateBody(slot.nativeId)
    }

    fun isActive(id: BodyId): Boolean = bodyInterface.isActive(requireSlot(id).nativeId)

    /**
     * Advances the accumulator by [deltaSeconds] and runs at most [JoltPhysicsConfig.maxSubSteps]
     * fixed steps. Returns the interpolation alpha in `[0, 1)` for the leftover time.
     *
     * No wall clock is consulted anywhere in this method.
     */
    fun step(deltaSeconds: Float): Float {
        ensureOpen()
        require(deltaSeconds.isFinite() && deltaSeconds >= 0f) {
            "Delta time must be finite and non-negative"
        }
        val fixedStep = config.fixedStepSeconds.toDouble()
        accumulator += deltaSeconds.toDouble()

        var subSteps = 0
        while (accumulator + TIME_EPSILON >= fixedStep && subSteps < config.maxSubSteps) {
            runOneStep()
            accumulator -= fixedStep
            subSteps++
        }
        if (accumulator < 0.0) {
            accumulator = 0.0
        }

        // If the caller fell too far behind, discard the backlog instead of spiralling. The next
        // call starts fresh with at most one fixed step of carried-over time.
        if (subSteps == config.maxSubSteps && accumulator >= fixedStep) {
            accumulator %= fixedStep
        }

        return (accumulator / fixedStep).toFloat().coerceIn(0f, MAX_ALPHA)
    }

    /** Advances exactly one fixed step, bypassing the accumulator. */
    fun stepFixed() {
        ensureOpen()
        runOneStep()
    }

    /**
     * Casts a ray from [origin] along [direction] up to [maxDistance] metres.
     *
     * [direction] is normalised internally. Only bodies whose layer bit is set in [layerMask]
     * are considered. Returns the closest hit, or `null` when nothing was hit.
     */
    fun raycast(
        origin: Vec3,
        direction: Vec3,
        maxDistance: Float,
        layerMask: Int = CollisionFilter3.ALL_LAYERS,
    ): JoltRaycastHit? {
        ensureOpen()
        require(maxDistance.isFinite() && maxDistance > 0f) {
            "Raycast max distance must be finite and positive"
        }
        val unit = direction.normalized()
        val ray = RRayCast(
            origin.toJoltRVec3(),
            Vec3(
                unit.x * maxDistance,
                unit.y * maxDistance,
                unit.z * maxDistance,
            ).toJoltVec3(),
        )
        val collector = AllHitCastRayCollector()
        val settings = RayCastSettings()
        try {
            system.getNarrowPhaseQuery().castRay(ray, settings, collector)
            var bestFraction = Float.POSITIVE_INFINITY
            var bestSlotIndex = -1
            var bestNativeId = -1
            var bestSubShape = -1
            for (index in 0 until collector.countHits()) {
                val hit = collector.get(index)
                val nativeId = hit.bodyId
                val slotIndex = nativeToSlot[nativeId] ?: continue
                val slot = slots[slotIndex]
                if (!slot.alive) continue
                if ((layerMask and (1 shl slot.filter.layer)) == 0) continue

                val fraction = hit.fraction
                if (!fraction.isFinite() || fraction < 0f || fraction > 1f) continue
                if (fraction < bestFraction) {
                    bestFraction = fraction
                    bestSlotIndex = slotIndex
                    bestNativeId = nativeId
                    bestSubShape = hit.subShapeId2
                }
            }
            if (bestSlotIndex < 0) {
                return null
            }

            val slot = slots[bestSlotIndex]
            val distance = bestFraction * maxDistance
            val point = origin + unit * distance
            val normal = surfaceNormal(bestNativeId, bestSubShape, point) ?: (-unit)
            return JoltRaycastHit(
                point = point,
                normal = normal,
                distance = distance,
                body = BodyId(bestSlotIndex, slot.generation),
            )
        } finally {
            collector.close()
            settings.close()
            ray.close()
        }
    }

    /** Returns and clears contact begin/end events produced by the last simulation step(s). */
    fun drainContactEvents(): List<JoltContactEvent> {
        ensureOpen()
        val result = contactEvents.toList()
        contactEvents.clear()
        return result
    }

    override fun close() {
        if (closed) {
            return
        }
        closed = true
        try {
            for (slot in slots) {
                if (!slot.alive) continue
                val nativeId = slot.nativeId
                nativeToSlot.remove(nativeId)
                runCatching { bodyInterface.destroyBody(nativeId) }
                slot.alive = false
                slot.shape?.let { shape -> runCatching { shape.close() } }
                slot.shape = null
            }
            liveBodyCount = 0
            activeContacts.clear()
            contactEvents.clear()
        } finally {
            runCatching { system.close() }
            runCatching { jobSystem.close() }
            runCatching { tempAllocator.close() }
            runCatching { objectPairFilter.close() }
            runCatching { objectVsBroadPhaseFilter.close() }
            runCatching { broadPhaseLayerMap.close() }
            runCatching { contactListener.close() }
        }
    }

    private fun runOneStep() {
        system.update(config.fixedStepSeconds, 1, tempAllocator, jobSystem)
        tickCount++
    }

    private fun surfaceNormal(nativeId: Int, subShapeId: Int, point: Vec3): Vec3? {
        val lock = BodyLockRead(system.getBodyLockInterface(), nativeId)
        return try {
            if (!lock.succeeded()) {
                null
            } else {
                val normal = lock.body.getWorldSpaceSurfaceNormal(
                    subShapeId,
                    point.toJoltRVec3(),
                )
                Vec3(normal.x, normal.y, normal.z)
            }
        } catch (_: RuntimeException) {
            null
        } finally {
            runCatching { lock.releaseLock() }
            runCatching { lock.close() }
        }
    }

    private fun requireSlot(id: BodyId): Slot {
        ensureOpen()
        require(id.index in slots.indices) { "Unknown body handle: $id" }
        val slot = slots[id.index]
        check(slot.alive && slot.generation == id.generation) {
            "Stale or destroyed body handle: $id"
        }
        return slot
    }

    private fun ensureOpen() {
        check(!closed) { "JoltPhysicsWorld is closed" }
    }

    private fun filterSlotFor(filter: CollisionFilter3): Int {
        val key = FilterKey(filter.layer, filter.mask)
        filterSlots[key]?.let { return it }
        check(filterSlots.size < config.maxCollisionFilterSlots) {
            "Too many distinct collision filters: at most ${config.maxCollisionFilterSlots} are supported"
        }
        val index = filterSlots.size
        for ((otherKey, otherIndex) in filterSlots) {
            val other = CollisionFilter3(otherKey.layer, otherKey.mask)
            setPairCollision(index, otherIndex, filter.collidesWith(other))
        }
        setPairCollision(index, index, filter.collidesWith(filter))
        filterSlots[key] = index
        return index
    }

    private fun setPairCollision(first: Int, second: Int, collides: Boolean) {
        if (collides) {
            objectPairFilter.enableCollision(first, second)
        } else {
            objectPairFilter.disableCollision(first, second)
        }
    }

    private fun createShape(shape: JoltShape): NativeShape = when (shape) {
        is JoltShape.Box -> {
            val half = shape.halfExtents
            val native = BoxShape(half.x, half.y, half.z)
            NativeShape(native, native)
        }

        is JoltShape.Sphere -> {
            val native = SphereShape(shape.radius)
            NativeShape(native, native)
        }

        is JoltShape.Capsule -> {
            val native = CapsuleShape(shape.radius, shape.halfHeight)
            NativeShape(native, native)
        }

        is JoltShape.Plane -> {
            val normal = shape.normal.normalized().toJoltVec3()
            val native = PlaneShape(
                com.github.stephengold.joltjni.Plane(normal, shape.constant),
            )
            NativeShape(native, native)
        }

        is JoltShape.ConvexHull -> {
            val settings = ConvexHullShapeSettings(shape.points.map { it.toJoltVec3() })
            val result = settings.create()
            try {
                check(result.isValid) {
                    "Invalid convex hull: ${result.error ?: "unknown error"}"
                }
                val native = result.get()
                NativeShape(native, native)
            } finally {
                result.close()
                settings.close()
            }
        }
    }

    private fun removeActiveContacts(nativeId: Int) {
        val iterator = activeContacts.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val first = (entry.key ushr 32).toInt()
            val second = (entry.key and 0xffffffffL).toInt()
            if (first == nativeId || second == nativeId) {
                if (!closed) {
                    contactEvents += JoltContactEvent(
                        JoltContactType.END,
                        entry.value.first,
                        entry.value.second,
                    )
                }
                iterator.remove()
            }
        }
    }

    private fun recordContact(body1Va: Long, body2Va: Long) {
        if (closed) return
        val firstId = runCatching { com.github.stephengold.joltjni.Body(body1Va).id }.getOrNull()
            ?: return
        val secondId = runCatching { com.github.stephengold.joltjni.Body(body2Va).id }.getOrNull()
            ?: return
        val firstSlotIndex = nativeToSlot[firstId] ?: return
        val secondSlotIndex = nativeToSlot[secondId] ?: return
        val firstSlot = slots[firstSlotIndex]
        val secondSlot = slots[secondSlotIndex]
        if (!firstSlot.alive || !secondSlot.alive) return
        if (firstSlot.type != JoltBodyType.DYNAMIC && secondSlot.type != JoltBodyType.DYNAMIC) {
            return
        }

        val first = BodyId(firstSlotIndex, firstSlot.generation)
        val second = BodyId(secondSlotIndex, secondSlot.generation)
        val key = contactKeyFromNative(firstId, secondId)
        if (activeContacts.putIfAbsent(key, first to second) == null) {
            contactEvents += JoltContactEvent(JoltContactType.BEGIN, first, second)
        }
    }

    private fun removeContact(body1Id: Int, body2Id: Int) {
        if (closed) return
        val key = contactKeyFromNative(body1Id, body2Id)
        val pair = activeContacts.remove(key) ?: return
        contactEvents += JoltContactEvent(JoltContactType.END, pair.first, pair.second)
    }

    private inner class WorldContactListener : CustomContactListener() {
        override fun onContactAdded(
            body1Va: Long,
            body2Va: Long,
            manifoldVa: Long,
            settingsVa: Long,
        ) {
            recordContact(body1Va, body2Va)
        }

        override fun onContactRemoved(pairVa: Long) {
            val pair = SubShapeIdPair(pairVa)
            removeContact(pair.body1Id, pair.body2Id)
        }
    }

    private class Slot {
        var generation: Int = 0
        var alive: Boolean = false
        var nativeId: Int = 0
        var type: JoltBodyType = JoltBodyType.STATIC
        var filter: CollisionFilter3 = CollisionFilter3()
        var shape: JoltPhysicsObject? = null
    }

    private data class FilterKey(val layer: Int, val mask: Int)

    private data class NativeShape(
        val owner: JoltPhysicsObject,
        val shape: ConstShape,
    )

    private companion object {
        const val TIME_EPSILON = 1e-9
        const val MAX_ALPHA = 0.99999994f

        fun contactKeyFromNative(first: Int, second: Int): Long {
            val low = first.toLong() and 0xffffffffL
            val high = second.toLong() and 0xffffffffL
            return if (low <= high) (low shl 32) or high else (high shl 32) or low
        }
    }
}

private fun JoltBodyType.toMotionType(): EMotionType = when (this) {
    JoltBodyType.STATIC -> EMotionType.Static
    JoltBodyType.KINEMATIC -> EMotionType.Kinematic
    JoltBodyType.DYNAMIC -> EMotionType.Dynamic
}

private fun Vec3.toJoltVec3(): com.github.stephengold.joltjni.Vec3 =
    com.github.stephengold.joltjni.Vec3(x, y, z)

private fun Vec3.toJoltRVec3(): RVec3 = RVec3(x.toDouble(), y.toDouble(), z.toDouble())

private fun Quat.toJoltQuat(): com.github.stephengold.joltjni.Quat =
    com.github.stephengold.joltjni.Quat(x, y, z, w).normalized()
