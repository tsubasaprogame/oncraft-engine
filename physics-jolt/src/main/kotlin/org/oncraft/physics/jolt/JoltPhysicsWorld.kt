package org.oncraft.physics.jolt

import com.github.stephengold.joltjni.AllHitCastRayCollector
import com.github.stephengold.joltjni.Body
import com.github.stephengold.joltjni.BodyCreationSettings
import com.github.stephengold.joltjni.BodyFilter
import com.github.stephengold.joltjni.BodyInterface
import com.github.stephengold.joltjni.BodyLockRead
import com.github.stephengold.joltjni.BoxShape
import com.github.stephengold.joltjni.BroadPhaseLayerInterfaceTable
import com.github.stephengold.joltjni.CapsuleShape
import com.github.stephengold.joltjni.CharacterVirtual
import com.github.stephengold.joltjni.CharacterVirtualSettings
import com.github.stephengold.joltjni.ConvexHullShapeSettings
import com.github.stephengold.joltjni.CustomContactListener
import com.github.stephengold.joltjni.ExtendedUpdateSettings
import com.github.stephengold.joltjni.FixedConstraintSettings
import com.github.stephengold.joltjni.Float3
import com.github.stephengold.joltjni.HeightFieldShapeSettings
import com.github.stephengold.joltjni.JobSystemSingleThreaded
import com.github.stephengold.joltjni.Jolt
import com.github.stephengold.joltjni.JoltPhysicsObject
import com.github.stephengold.joltjni.LinearCurve
import com.github.stephengold.joltjni.MeshShapeSettings
import com.github.stephengold.joltjni.ObjectLayerPairFilterTable
import com.github.stephengold.joltjni.ObjectVsBroadPhaseLayerFilterTable
import com.github.stephengold.joltjni.PhysicsSystem
import com.github.stephengold.joltjni.PhysicsMaterialList
import com.github.stephengold.joltjni.PlaneShape
import com.github.stephengold.joltjni.RRayCast
import com.github.stephengold.joltjni.RVec3
import com.github.stephengold.joltjni.RayCastSettings
import com.github.stephengold.joltjni.ShapeFilter
import com.github.stephengold.joltjni.SphereShape
import com.github.stephengold.joltjni.SubShapeIdPair
import com.github.stephengold.joltjni.TempAllocatorMalloc
import com.github.stephengold.joltjni.TwoBodyConstraint
import com.github.stephengold.joltjni.VehicleCollisionTester
import com.github.stephengold.joltjni.VehicleCollisionTesterRay
import com.github.stephengold.joltjni.VehicleConstraint
import com.github.stephengold.joltjni.VehicleConstraintSettings
import com.github.stephengold.joltjni.VehicleStepListener
import com.github.stephengold.joltjni.WheelSettingsWv
import com.github.stephengold.joltjni.WheeledVehicleController
import com.github.stephengold.joltjni.WheeledVehicleControllerSettings
import com.github.stephengold.joltjni.enumerate.EActivation
import com.github.stephengold.joltjni.enumerate.EConstraintSpace
import com.github.stephengold.joltjni.enumerate.EMotionQuality
import com.github.stephengold.joltjni.enumerate.EMotionType
import com.github.stephengold.joltjni.enumerate.EOverrideMassProperties
import com.github.stephengold.joltjni.enumerate.ESpringMode
import com.github.stephengold.joltjni.enumerate.ETransmissionMode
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

    private val vehicleSlots = ArrayList<VehicleSlot>()
    private val freeVehicleSlots = ArrayDeque<Int>()
    private val vehicleByChassisSlot = HashMap<Int, VehicleId>()

    private val characterSlots = ArrayList<CharacterSlot>()
    private val freeCharacterSlots = ArrayDeque<Int>()

    private val constraintSlots = ArrayList<ConstraintSlot>()
    private val freeConstraintSlots = ArrayDeque<Int>()
    private val constraintIndicesByBody = HashMap<Int, LinkedHashSet<Int>>()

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

    /** Number of live vehicles. */
    val vehicleCount: Int
        get() = vehicleSlots.count { it.alive }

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
                definition.mass?.let { mass ->
                    val massProperties = getMassProperties()
                    try {
                        massProperties.scaleToMass(mass)
                        setMassPropertiesOverride(massProperties)
                        setOverrideMassProperties(
                            EOverrideMassProperties.MassAndInertiaProvided,
                        )
                    } finally {
                        massProperties.close()
                    }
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

    /**
     * Destroys a body immediately. Destroying an already destroyed handle is rejected.
     *
     * A vehicle chassis must be destroyed through its [JoltVehicle]; destroying it directly
     * would leave the native vehicle constraint with a dangling body pointer.
     */
    fun destroyBody(id: BodyId) {
        val slot = requireSlot(id)
        check(!vehicleByChassisSlot.containsKey(id.index)) {
            "Body $id is a vehicle chassis; close the vehicle instead"
        }
        destroyBodySlot(slot, id.index)
    }

    private fun destroyBodySlot(slot: Slot, index: Int) {
        val nativeId = slot.nativeId
        // Constraints referencing this body must be removed before the body disappears.
        removeConstraintsForBody(index)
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
            freeSlots.addLast(index)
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

    // ---------------------------------------------------------------------------------------
    // Fixed constraints (breakable assemblies)
    // ---------------------------------------------------------------------------------------

    /** Number of live user-created constraints. Vehicle constraints are not included. */
    val constraintCount: Int
        get() = constraintSlots.count { it.alive }

    /**
     * Creates a rigid fixed constraint between [bodyA] and [bodyB] and returns its stable handle.
     *
     * At least one body must be dynamic. When [worldPoint] is `null` Jolt auto-detects a pivot
     * from the current body poses; otherwise the pivot is the supplied world-space point. Bodies
     * must be alive and distinct.
     *
     * **Lifetime:** the constraint is owned by this world. It is removed automatically when
     * either body is destroyed, when [removeConstraint] is called, or when the world is closed.
     * Destroying a body while a constraint still references it is therefore safe, but callers
     * should still remove constraints explicitly when they want to model a breakable joint.
     * A stale handle never operates on a recycled slot.
     */
    fun createFixedConstraint(
        bodyA: BodyId,
        bodyB: BodyId,
        worldPoint: Vec3? = null,
    ): ConstraintId {
        ensureOpen()
        require(bodyA != bodyB) { "A constraint needs two distinct bodies" }
        val slotA = requireSlot(bodyA)
        val slotB = requireSlot(bodyB)
        require(
            slotA.type == JoltBodyType.DYNAMIC || slotB.type == JoltBodyType.DYNAMIC,
        ) {
            "At least one constrained body must be dynamic"
        }

        var settings: FixedConstraintSettings? = null
        var native: TwoBodyConstraint? = null
        var added = false
        try {
            settings = FixedConstraintSettings()
            if (worldPoint == null) {
                settings.setAutoDetectPoint(true)
            } else {
                settings.setSpace(EConstraintSpace.WorldSpace)
                val point = worldPoint.toJoltRVec3()
                settings.setPoint1(point)
                settings.setPoint2(point)
            }
            native = settings.create(bodyFor(bodyA), bodyFor(bodyB))
            system.addConstraint(native)
            added = true

            val index = if (freeConstraintSlots.isEmpty()) {
                constraintSlots.add(ConstraintSlot())
                constraintSlots.lastIndex
            } else {
                freeConstraintSlots.removeFirst()
            }
            val slot = constraintSlots[index]
            slot.alive = true
            slot.native = native
            slot.bodyA = bodyA
            slot.bodyB = bodyB
            constraintIndicesByBody.getOrPut(bodyA.index) { LinkedHashSet() }.add(index)
            constraintIndicesByBody.getOrPut(bodyB.index) { LinkedHashSet() }.add(index)
            return ConstraintId(index, slot.generation)
        } catch (error: Throwable) {
            if (added) {
                runCatching { native?.let(system::removeConstraint) }
            }
            runCatching { native?.close() }
            throw error
        } finally {
            runCatching { settings?.close() }
        }
    }

    /** Removes a fixed constraint. A stale or already removed handle is rejected. */
    fun removeConstraint(id: ConstraintId) {
        ensureOpen()
        removeConstraintSlot(requireConstraintSlot(id), id.index)
    }

    fun isConstraintAlive(id: ConstraintId): Boolean {
        ensureOpen()
        return id.index in constraintSlots.indices &&
            constraintSlots[id.index].alive &&
            constraintSlots[id.index].generation == id.generation
    }

    /** Body pair attached by a live constraint, in creation order. */
    fun constraintBodies(id: ConstraintId): Pair<BodyId, BodyId> {
        val slot = requireConstraintSlot(id)
        return slot.bodyA to slot.bodyB
    }

    // ---------------------------------------------------------------------------------------
    // Vehicles
    // ---------------------------------------------------------------------------------------

    /**
     * Creates a wheeled vehicle: a dynamic chassis body plus Jolt's [VehicleConstraint] and
     * [WheeledVehicleController].
     *
     * The returned [JoltVehicle] is owned by this world. Close it explicitly, or close the
     * world to release every vehicle before its bodies are destroyed.
     */
    fun createVehicle(
        config: JoltVehicleConfig = JoltVehicleConfig(),
        transform: PhysicsTransform3 = PhysicsTransform3.IDENTITY,
    ): JoltVehicle {
        ensureOpen()
        val axles = drivenAxles(config)
        val chassis = createBody(
            JoltBodyDef(
                shape = config.chassis.toJoltShape(),
                type = JoltBodyType.DYNAMIC,
                transform = transform,
                material = PhysicsMaterial3(friction = config.chassisFriction),
                filter = config.collisionFilter,
                ccd = true,
                angularDamping = 0.05f,
                mass = config.mass,
            ),
        )

        val wheelSettings = ArrayList<WheelSettingsWv>(config.wheels.size)
        var controllerSettings: WheeledVehicleControllerSettings? = null
        var constraintSettings: VehicleConstraintSettings? = null
        var constraint: VehicleConstraint? = null
        var stepListener: VehicleStepListener? = null
        var tester: VehicleCollisionTesterRay? = null
        var constraintAdded = false
        var listenerAdded = false
        var created = false
        var allocatedSlot: Int? = null
        try {
            // The wheel collision tester uses the same Jolt object layer as the chassis, so
            // wheel casts obey the same collision filter as the vehicle body.
            val objectLayer = filterSlotFor(config.collisionFilter)
            val nativeBody = bodyFor(chassis)

            for (wheel in config.wheels) {
                wheelSettings += createWheelSettings(wheel, config)
            }

            controllerSettings = WheeledVehicleControllerSettings()
            configureController(controllerSettings, config, axles)

            constraintSettings = VehicleConstraintSettings().apply {
                setUp(Vec3.UNIT_Y.toJoltVec3())
                setForward(Vec3(0f, 0f, 1f).toJoltVec3())
                setMaxPitchRollAngle(config.maxPitchRollAngle)
                setController(controllerSettings)
                addWheels(*wheelSettings.toTypedArray())
            }

            constraint = VehicleConstraint(nativeBody, constraintSettings).apply {
                tester = VehicleCollisionTesterRay(objectLayer, Vec3.UNIT_Y.toJoltVec3())
                setVehicleCollisionTester(tester)
            }

            system.addConstraint(constraint)
            constraintAdded = true
            stepListener = constraint.stepListener
            system.addStepListener(stepListener)
            listenerAdded = true

            val index = if (freeVehicleSlots.isEmpty()) {
                vehicleSlots.add(VehicleSlot())
                vehicleSlots.lastIndex
            } else {
                freeVehicleSlots.removeFirst()
            }
            allocatedSlot = index
            val slot = vehicleSlots[index]
            slot.alive = true
            slot.chassis = chassis
            slot.constraint = constraint
            slot.stepListener = stepListener
            slot.tester = tester
            slot.controller = constraint.controller as WheeledVehicleController
            slot.input = JoltVehicleInput.IDLE

            val id = VehicleId(index, slot.generation)
            val vehicle = JoltVehicle(this, id, config, chassis)
            slot.vehicle = vehicle
            vehicleByChassisSlot[chassis.index] = id
            created = true
            return vehicle
        } finally {
            // Wheel settings and settings objects are copied into the native constraint.
            wheelSettings.forEach { runCatching { it.close() } }
            runCatching { constraintSettings?.close() }
            runCatching { controllerSettings?.close() }

            if (!created) {
                allocatedSlot?.let { index ->
                    val slot = vehicleSlots[index]
                    slot.alive = false
                    slot.generation = (slot.generation + 1) and Int.MAX_VALUE
                    freeVehicleSlots.addLast(index)
                }
                if (listenerAdded) {
                    runCatching { stepListener?.let(system::removeStepListener) }
                }
                if (constraintAdded) {
                    runCatching { constraint?.let(system::removeConstraint) }
                }
                runCatching { stepListener?.close() }
                runCatching { constraint?.close() }
                runCatching { tester?.close() }
                if (!closed) {
                    runCatching { destroyBody(chassis) }
                }
            }
        }
    }

    /** Tests whether [id] still refers to a live vehicle. */
    fun isVehicleAlive(id: VehicleId): Boolean {
        ensureOpen()
        return id.index in vehicleSlots.indices &&
            vehicleSlots[id.index].alive &&
            vehicleSlots[id.index].generation == id.generation
    }

    /** Chassis body handle of a live vehicle. */
    fun vehicleChassis(id: VehicleId): BodyId = requireVehicleSlot(id).chassis

    fun vehicleTransform(id: VehicleId): PhysicsTransform3 =
        transform(requireVehicleSlot(id).chassis)

    fun vehicleLinearVelocity(id: VehicleId): Vec3 =
        linearVelocity(requireVehicleSlot(id).chassis)

    fun vehicleAngularVelocity(id: VehicleId): Vec3 =
        angularVelocity(requireVehicleSlot(id).chassis)

    fun vehicleInput(id: VehicleId): JoltVehicleInput = requireVehicleSlot(id).input

    /** Applies driver input; it stays in effect until replaced or the vehicle is reset. */
    fun setVehicleInput(id: VehicleId, input: JoltVehicleInput) {
        val slot = requireVehicleSlot(id)
        slot.input = input
        slot.controller?.setDriverInput(input.throttle, input.steer, input.brake, input.handbrake)
        if (input != JoltVehicleInput.IDLE) {
            // A settled vehicle sleeps; Jolt's controller only vetoes sleep on the step after
            // input arrives, so wake the chassis explicitly.
            bodyInterface.activateBody(requireSlot(slot.chassis).nativeId)
        }
    }

    /**
     * Teleports a vehicle, clears linear/angular velocity, resets the controller to idle
     * (neutral gear, idle RPM) and clears driver input.
     */
    fun resetVehicle(id: VehicleId, transform: PhysicsTransform3) {
        val slot = requireVehicleSlot(id)
        setTransform(slot.chassis, transform)
        setLinearVelocity(slot.chassis, Vec3.ZERO)
        setAngularVelocity(slot.chassis, Vec3.ZERO)
        activate(slot.chassis)
        slot.input = JoltVehicleInput.IDLE
        slot.controller?.let { controller ->
            controller.setDriverInput(0f, 0f, 0f, 0f)
            controller.engine?.setCurrentRpm(controller.engine.minRpm)
            controller.transmission?.set(0, 1f)
        }
    }

    /** Destroys a vehicle, its native constraint and its chassis body. */
    fun destroyVehicle(id: VehicleId) {
        ensureOpen()
        val slot = requireVehicleSlot(id)
        destroyVehicleResources(slot, id.index)
    }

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

    // === virtual characters ===

    /** Number of live virtual characters. */
    val characterCount: Int
        get() = characterSlots.count { it.alive }

    /**
     * Creates a Jolt `CharacterVirtual` and returns its stable handle.
     *
     * The character is not a rigid body and does not appear in [raycast] hits.
     * Move it with [moveCharacter]; it resolves collisions against the world.
     */
    fun createCharacter(definition: JoltCharacterDef): CharacterId {
        ensureOpen()
        val filterSlot = filterSlotFor(definition.filter)
        val shape = CapsuleShape(definition.shape.radius, definition.shape.halfHeight)
        val settings = CharacterVirtualSettings()
        var character: CharacterVirtual? = null
        try {
            settings.setShape(shape)
            settings.setMaxSlopeAngle(
                Math.toRadians(definition.maxSlopeAngleDegrees.toDouble()).toFloat(),
            )
            settings.setUp(Vec3.UNIT_Y.toJoltVec3())
            settings.setCharacterPadding(definition.characterPadding)
            settings.setMass(definition.mass)
            settings.setMaxStrength(definition.maxStrength)
            settings.setEnhancedInternalEdgeRemoval(true)
            character = CharacterVirtual(
                settings,
                definition.transform.position.toJoltRVec3(),
                definition.transform.rotation.toJoltQuat(),
                0L,
                system,
            )
        } catch (error: Throwable) {
            runCatching { character?.close() }
            runCatching { settings.close() }
            runCatching { shape.close() }
            throw error
        } finally {
            runCatching { settings.close() }
        }

        val index = if (freeCharacterSlots.isEmpty()) {
            characterSlots.add(CharacterSlot())
            characterSlots.lastIndex
        } else {
            freeCharacterSlots.removeFirst()
        }
        val slot = characterSlots[index]
        slot.alive = true
        slot.character = character
        slot.shape = shape
        slot.capsule = definition.shape
        slot.filter = definition.filter
        slot.extendedSettings = ExtendedUpdateSettings()
        slot.groundLayerMask = definition.groundLayerMask
        slot.maxSlopeCos = kotlin.math.cos(
            Math.toRadians(definition.maxSlopeAngleDegrees.toDouble()).toFloat(),
        )
        return CharacterId(index, slot.generation)
    }

    /** Destroys a virtual character and releases its native objects. */
    fun destroyCharacter(id: CharacterId) {
        val slot = requireCharacterSlot(id)
        closeCharacterSlot(slot, id.index)
    }

    fun isCharacterAlive(id: CharacterId): Boolean {
        ensureOpen()
        return id.index in characterSlots.indices &&
            characterSlots[id.index].alive &&
            characterSlots[id.index].generation == id.generation
    }

    /** Convenience wrapper for a live character handle. */
    fun character(id: CharacterId): JoltCharacter {
        requireCharacterSlot(id)
        return JoltCharacter(id, this)
    }

    /** Reads the character transform, velocity and ground-probe result. */
    fun characterState(id: CharacterId): JoltCharacterState {
        val slot = requireCharacterSlot(id)
        val character = slot.character
            ?: error("Character slot ${id.index} has no native character")
        val position = character.position
        val rotation = character.rotation
        val velocity = character.linearVelocity
        val transform = PhysicsTransform3(
            position = Vec3(
                position.xx().toFloat(),
                position.yy().toFloat(),
                position.zz().toFloat(),
            ),
            rotation = Quat(rotation.x, rotation.y, rotation.z, rotation.w),
        )
        val ground = groundHit(slot, transform.position)
        val supported = ground != null &&
            velocity.y <= SUPPORTED_MAX_UPWARD_SPEED
        return JoltCharacterState(
            transform = transform,
            linearVelocity = Vec3(velocity.x, velocity.y, velocity.z),
            supported = supported,
            groundNormal = ground?.normal,
        )
    }

    /** Sets the velocity used by the next [moveCharacter] call. */
    fun setCharacterLinearVelocity(id: CharacterId, velocity: Vec3) {
        val character = requireCharacterSlot(id).character
            ?: error("Character slot ${id.index} has no native character")
        character.setLinearVelocity(velocity.toJoltVec3())
    }

    /**
     * Adds world gravity to the character's velocity for one fixed step.
     *
     * Jolt's `CharacterVirtual` deliberately does not integrate gravity into its
     * linear velocity: the caller owns the velocity. Controllers should call
     * this before [moveCharacter] when the character is airborne.
     */
    fun applyCharacterGravity(id: CharacterId, deltaSeconds: Float) {
        require(deltaSeconds.isFinite() && deltaSeconds > 0f) {
            "deltaSeconds must be finite and positive"
        }
        val character = requireCharacterSlot(id).character
            ?: error("Character slot ${id.index} has no native character")
        val velocity = character.linearVelocity
        character.setLinearVelocity(
            velocity.x + gravityValue.x * deltaSeconds,
            velocity.y + gravityValue.y * deltaSeconds,
            velocity.z + gravityValue.z * deltaSeconds,
        )
    }

    /**
     * Advances the character by one fixed step.
     *
     * `extendedUpdate` resolves collisions, sticks the character to floors and
     * walks stairs using Jolt's default extended-update settings. It does not
     * apply gravity; call [applyCharacterGravity] first when airborne.
     */
    fun moveCharacter(id: CharacterId, deltaSeconds: Float) {
        require(deltaSeconds.isFinite() && deltaSeconds > 0f) {
            "deltaSeconds must be finite and positive"
        }
        val slot = requireCharacterSlot(id)
        val character = slot.character
            ?: error("Character slot ${id.index} has no native character")
        val extendedSettings = slot.extendedSettings
            ?: error("Character slot ${id.index} has no extended-update settings")
        val filterSlot = filterSlotFor(slot.filter)
        val broadPhaseFilter = system.getDefaultBroadPhaseLayerFilter(filterSlot)
        val objectLayerFilter = system.getDefaultLayerFilter(filterSlot)
        val bodyFilter = BodyFilter()
        val shapeFilter = ShapeFilter()
        try {
            character.extendedUpdate(
                deltaSeconds,
                gravityValue.toJoltVec3(),
                extendedSettings,
                broadPhaseFilter,
                objectLayerFilter,
                bodyFilter,
                shapeFilter,
                tempAllocator,
            )
        } finally {
            runCatching { shapeFilter.close() }
            runCatching { bodyFilter.close() }
            runCatching { objectLayerFilter.close() }
            runCatching { broadPhaseFilter.close() }
        }
    }

    /** Teleports the character and clears its velocity. */
    fun teleportCharacter(id: CharacterId, transform: PhysicsTransform3) {
        val character = requireCharacterSlot(id).character
            ?: error("Character slot ${id.index} has no native character")
        character.setPosition(transform.position.toJoltRVec3())
        character.setRotation(transform.rotation.toJoltQuat())
        character.setLinearVelocity(0f, 0f, 0f)
        character.updateGroundVelocity()
    }

    private fun requireCharacterSlot(id: CharacterId): CharacterSlot {
        ensureOpen()
        require(id.index in characterSlots.indices) { "Unknown character handle: $id" }
        val slot = characterSlots[id.index]
        check(slot.alive && slot.generation == id.generation) {
            "Stale or destroyed character handle: $id"
        }
        return slot
    }

    private fun closeCharacterSlot(slot: CharacterSlot, index: Int) {
        runCatching { slot.character?.close() }
        runCatching { slot.shape?.close() }
        runCatching { slot.extendedSettings?.close() }
        slot.character = null
        slot.shape = null
        slot.extendedSettings = null
        slot.alive = false
        slot.generation = (slot.generation + 1) and Int.MAX_VALUE
        freeCharacterSlots.addLast(index)
    }

    private fun groundHit(slot: CharacterSlot, position: Vec3): JoltRaycastHit? {
        val capsule = slot.capsule
        val probeDistance = capsule.halfHeight + capsule.radius + GROUND_PROBE_MARGIN
        val hit = raycast(
            origin = position,
            direction = Vec3(0f, -1f, 0f),
            maxDistance = probeDistance,
            layerMask = slot.groundLayerMask,
        ) ?: return null
        return if (hit.normal.y >= slot.maxSlopeCos) hit else null
    }

    override fun close() {
        if (closed) {
            return
        }
        closed = true
        try {
            for (characterSlot in characterSlots) {
                if (!characterSlot.alive) continue
                runCatching { characterSlot.character?.close() }
                runCatching { characterSlot.shape?.close() }
                runCatching { characterSlot.extendedSettings?.close() }
                characterSlot.character = null
                characterSlot.shape = null
                characterSlot.extendedSettings = null
                characterSlot.alive = false
            }
            // User constraints reference bodies; remove them before any body or vehicle is
            // destroyed. Vehicle constraints are released by destroyVehicleResources below.
            for (index in constraintSlots.indices) {
                val constraintSlot = constraintSlots[index]
                if (constraintSlot.alive) {
                    removeConstraintSlot(constraintSlot, index)
                }
            }
            // Vehicles must be detached before their chassis bodies are destroyed.
            for (index in vehicleSlots.indices) {
                val vehicleSlot = vehicleSlots[index]
                if (vehicleSlot.alive) {
                    destroyVehicleResources(vehicleSlot, index)
                }
            }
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
        capturePreStepVelocities()
        system.update(config.fixedStepSeconds, 1, tempAllocator, jobSystem)
        tickCount++
    }

    private fun capturePreStepVelocities() {
        for (index in slots.indices) {
            val slot = slots[index]
            if (!slot.alive) continue
            val velocity = bodyInterface.getLinearVelocity(slot.nativeId)
            slot.preStepVelocity = Vec3(velocity.x, velocity.y, velocity.z)
        }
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

    private fun requireVehicleSlot(id: VehicleId): VehicleSlot {
        ensureOpen()
        require(id.index in vehicleSlots.indices) { "Unknown vehicle handle: $id" }
        val slot = vehicleSlots[id.index]
        check(slot.alive && slot.generation == id.generation) {
            "Stale or destroyed vehicle handle: $id"
        }
        return slot
    }

    private fun requireConstraintSlot(id: ConstraintId): ConstraintSlot {
        ensureOpen()
        require(id.index in constraintSlots.indices) { "Unknown constraint handle: $id" }
        val slot = constraintSlots[id.index]
        check(slot.alive && slot.generation == id.generation) {
            "Stale or destroyed constraint handle: $id"
        }
        return slot
    }

    private fun removeConstraintSlot(slot: ConstraintSlot, index: Int) {
        if (!slot.alive) return
        val native = slot.native
        try {
            runCatching { native?.let(system::removeConstraint) }
        } finally {
            runCatching { native?.close() }
            slot.alive = false
            slot.native = null
            slot.generation = (slot.generation + 1) and Int.MAX_VALUE
            unlinkConstraint(slot.bodyA.index, index)
            unlinkConstraint(slot.bodyB.index, index)
            freeConstraintSlots.addLast(index)
        }
    }

    private fun unlinkConstraint(bodyIndex: Int, constraintIndex: Int) {
        val set = constraintIndicesByBody[bodyIndex] ?: return
        set.remove(constraintIndex)
        if (set.isEmpty()) {
            constraintIndicesByBody.remove(bodyIndex)
        }
    }

    private fun removeConstraintsForBody(bodyIndex: Int) {
        val indices = constraintIndicesByBody[bodyIndex]?.toList()?.sorted() ?: return
        for (index in indices) {
            if (index in constraintSlots.indices) {
                val slot = constraintSlots[index]
                if (slot.alive) {
                    removeConstraintSlot(slot, index)
                }
            }
        }
    }

    private fun bodyFor(id: BodyId): Body {
        val slot = requireSlot(id)
        val lock = BodyLockRead(system.getBodyLockInterface(), slot.nativeId)
        try {
            check(lock.succeeded()) { "Body $id is not available to the body lock interface" }
            return lock.body as Body
        } finally {
            runCatching { lock.releaseLock() }
            runCatching { lock.close() }
        }
    }

    private fun destroyVehicleResources(slot: VehicleSlot, index: Int) {
        val constraint = slot.constraint
        val listener = slot.stepListener
        try {
            if (listener != null) {
                runCatching { system.removeStepListener(listener) }
            }
            if (constraint != null) {
                runCatching { system.removeConstraint(constraint) }
            }
        } finally {
            runCatching { listener?.close() }
            runCatching { constraint?.close() }
            runCatching { slot.tester?.close() }

            slot.vehicle?.markClosed()
            slot.vehicle = null
            vehicleByChassisSlot.remove(slot.chassis.index)

            val chassisSlot = slots.getOrNull(slot.chassis.index)
            if (
                chassisSlot != null &&
                chassisSlot.alive &&
                chassisSlot.generation == slot.chassis.generation
            ) {
                destroyBodySlot(chassisSlot, slot.chassis.index)
            }

            slot.alive = false
            slot.constraint = null
            slot.stepListener = null
            slot.tester = null
            slot.controller = null
            slot.generation = (slot.generation + 1) and Int.MAX_VALUE
            freeVehicleSlots.addLast(index)
        }
    }

    private fun drivenAxles(config: JoltVehicleConfig): List<Axle> {
        val front = config.wheels.indices.filter { config.wheels[it].position.z > 0f }
        val rear = config.wheels.indices.filter { config.wheels[it].position.z < 0f }

        fun axle(indices: List<Int>): Axle? {
            if (indices.isEmpty()) return null
            val sorted = indices.sortedBy { config.wheels[it].position.x }
            return Axle(
                left = sorted.first(),
                right = if (sorted.size >= 2) sorted.last() else -1,
            )
        }

        return when (config.driveMode) {
            JoltDriveMode.REAR_WHEEL_DRIVE -> listOfNotNull(axle(rear)).also {
                require(it.isNotEmpty()) {
                    "Rear-wheel drive requires at least one wheel with position.z < 0"
                }
            }

            JoltDriveMode.FRONT_WHEEL_DRIVE -> listOfNotNull(axle(front)).also {
                require(it.isNotEmpty()) {
                    "Front-wheel drive requires at least one wheel with position.z > 0"
                }
            }

            JoltDriveMode.ALL_WHEEL_DRIVE -> buildList {
                axle(front)?.let(::add)
                axle(rear)?.let(::add)
                require(isNotEmpty()) {
                    "All-wheel drive requires front or rear wheels"
                }
            }
        }
    }

    private fun configureController(
        controller: WheeledVehicleControllerSettings,
        config: JoltVehicleConfig,
        axles: List<Axle>,
    ) {
        controller.engine.apply {
            setMaxTorque(config.engineMaxTorque)
            setMinRpm(config.engineMinRpm)
            setMaxRpm(config.engineMaxRpm)
        }
        controller.transmission.apply {
            setMode(ETransmissionMode.Auto)
            setGearRatios(*config.gearRatios.toFloatArray())
            setReverseGearRatios(-2.9f)
        }
        controller.setNumDifferentials(axles.size)
        val torquePerAxle = 1f / axles.size
        axles.forEachIndexed { index, axle ->
            controller.getDifferential(index).apply {
                setLeftWheel(axle.left)
                setRightWheel(axle.right)
                setDifferentialRatio(config.differentialRatio)
                setEngineTorqueRatio(torquePerAxle)
                setLeftRightSplit(0.5f)
            }
        }
    }

    private fun createWheelSettings(
        wheel: JoltWheelConfig,
        config: JoltVehicleConfig,
    ): WheelSettingsWv = WheelSettingsWv().apply {
        setPosition(wheel.position.toJoltVec3())
        setRadius(wheel.radius)
        setWidth(wheel.width)
        setSuspensionMinLength(wheel.suspensionMinLength)
        setSuspensionMaxLength(wheel.suspensionMaxLength)
        setSuspensionDirection(Vec3(0f, -1f, 0f).toJoltVec3())
        setSuspensionForcePoint(wheel.position.toJoltVec3())
        setEnableSuspensionForcePoint(true)
        setSteeringAxis(Vec3.UNIT_Y.toJoltVec3())
        setWheelUp(Vec3.UNIT_Y.toJoltVec3())
        setWheelForward(Vec3(0f, 0f, 1f).toJoltVec3())

        // Only front wheels steer; only rear wheels use the hand brake.
        setMaxSteerAngle(if (wheel.position.z > 0f) config.maxSteerAngle else 0f)
        setMaxBrakeTorque(config.brakeTorque)
        setMaxHandBrakeTorque(if (wheel.position.z < 0f) config.handBrakeTorque else 0f)

        suspensionSpring.apply {
            setMode(ESpringMode.FrequencyAndDamping)
            setFrequency(wheel.suspensionFrequencyHz)
            setDamping(wheel.suspensionDamping)
        }

        val longitudinal = LinearCurve().apply {
            addPoint(0f, 0f)
            addPoint(0.06f, 1.2f * config.wheelFriction)
            addPoint(0.2f, 1.0f * config.wheelFriction)
        }
        val lateral = LinearCurve().apply {
            addPoint(0f, 0f)
            addPoint(3f, 1.2f * config.wheelFriction)
            addPoint(20f, 1.0f * config.wheelFriction)
        }
        try {
            setLongitudinalFriction(longitudinal)
            setLateralFriction(lateral)
        } finally {
            longitudinal.close()
            lateral.close()
        }
    }

    private data class Axle(val left: Int, val right: Int)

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

        is JoltShape.HeightField -> {
            val materials = PhysicsMaterialList()
            try {
                val settings = HeightFieldShapeSettings(
                    shape.heights,
                    shape.offset.toJoltVec3(),
                    shape.scale.toJoltVec3(),
                    shape.sampleCount,
                    null,
                    materials,
                )
                try {
                    settings.setBitsPerSample(shape.bitsPerSample)
                    val result = settings.create()
                    try {
                        check(result.isValid) {
                            "Invalid height field: ${result.error ?: "unknown error"}"
                        }
                        val native = result.get()
                        NativeShape(native, native)
                    } finally {
                        result.close()
                    }
                } finally {
                    settings.close()
                }
            } finally {
                materials.close()
            }
        }

        is JoltShape.TriangleMesh -> {
            val settings = MeshShapeSettings()
            try {
                val vertexCount = shape.vertexCount
                val triangleCount = shape.triangleCount
                settings.reserveTriangleVertices(vertexCount)
                settings.reserveIndexedTriangles(triangleCount)
                for (index in 0 until vertexCount) {
                    val base = index * 3
                    settings.addTriangleVertex(
                        Float3(shape.vertices[base], shape.vertices[base + 1], shape.vertices[base + 2]),
                    )
                }
                for (index in 0 until triangleCount) {
                    val base = index * 3
                    settings.addIndexedTriangle(
                        shape.indices[base],
                        shape.indices[base + 1],
                        shape.indices[base + 2],
                    )
                }
                val result = settings.create()
                try {
                    check(result.isValid) {
                        "Invalid triangle mesh: ${result.error ?: "unknown error"}"
                    }
                    val native = result.get()
                    NativeShape(native, native)
                } finally {
                    result.close()
                }
            } finally {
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
            val relativeSpeed = (firstSlot.preStepVelocity - secondSlot.preStepVelocity).length()
            contactEvents += JoltContactEvent(
                JoltContactType.BEGIN,
                first,
                second,
                relativeSpeed = relativeSpeed,
            )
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
        var preStepVelocity: Vec3 = Vec3.ZERO
    }

    private class ConstraintSlot {
        var generation: Int = 0
        var alive: Boolean = false
        var native: TwoBodyConstraint? = null
        var bodyA: BodyId = BodyId(0, 0)
        var bodyB: BodyId = BodyId(0, 0)
    }

    private class VehicleSlot {
        var generation: Int = 0
        var alive: Boolean = false
        var chassis: BodyId = BodyId(0, 0)
        var constraint: VehicleConstraint? = null
        var stepListener: VehicleStepListener? = null
        var tester: VehicleCollisionTester? = null
        var controller: WheeledVehicleController? = null
        var vehicle: JoltVehicle? = null
        var input: JoltVehicleInput = JoltVehicleInput.IDLE
    }

    private class CharacterSlot {
        var generation: Int = 0
        var alive: Boolean = false
        var character: CharacterVirtual? = null
        var shape: JoltPhysicsObject? = null
        var capsule: JoltShape.Capsule = JoltShape.Capsule(radius = 0.35f, halfHeight = 0.55f)
        var filter: CollisionFilter3 = CollisionFilter3()
        var extendedSettings: ExtendedUpdateSettings? = null
        var groundLayerMask: Int = CollisionFilter3.ALL_LAYERS
        var maxSlopeCos: Float = 0.70710677f
    }

    private data class FilterKey(val layer: Int, val mask: Int)

    private data class NativeShape(
        val owner: JoltPhysicsObject,
        val shape: ConstShape,
    )

    private companion object {
        const val TIME_EPSILON = 1e-9
        const val MAX_ALPHA = 0.99999994f
        const val GROUND_PROBE_MARGIN = 0.2f
        const val SUPPORTED_MAX_UPWARD_SPEED = 0.1f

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

internal fun Vec3.toJoltRVec3(): RVec3 = RVec3(x.toDouble(), y.toDouble(), z.toDouble())

internal fun Quat.toJoltQuat(): com.github.stephengold.joltjni.Quat =
    com.github.stephengold.joltjni.Quat(x, y, z, w).normalized()
