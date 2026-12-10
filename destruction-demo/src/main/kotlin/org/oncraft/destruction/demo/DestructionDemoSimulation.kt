package org.oncraft.destruction.demo

import org.oncraft.destruction.DamageRules
import org.oncraft.destruction.PartId
import org.oncraft.destruction.jolt.AssemblyVisualSnapshot
import org.oncraft.destruction.jolt.BreakableAssembly
import org.oncraft.destruction.jolt.BreakableAssemblySpec
import org.oncraft.destruction.jolt.JoltDestructionDemo
import org.oncraft.physics.jolt.JoltBodyDef
import org.oncraft.physics.jolt.JoltBodyType
import org.oncraft.physics.jolt.JoltPhysicsConfig
import org.oncraft.physics.jolt.JoltPhysicsWorld
import org.oncraft.physics.jolt.JoltShape
import org.oncraft.physics.jolt.PhysicsMaterial3
import org.oncraft.physics.jolt.PhysicsTransform3
import org.oncraft.physics.jolt.Vec3
import org.oncraft.render.api.RenderSnapshot

/**
 * Tick-driven destruction demo.
 *
 * It owns one [JoltPhysicsWorld] with a static ground box and one deterministic
 * [BreakableAssembly] built from [JoltDestructionDemo]. A fixed 60 Hz script applies a heavy
 * impulse to one authored part at fixed tick intervals; the assembly is reset on a fixed cycle
 * boundary so the demo loops. No wall clock or RNG participates in the simulation state.
 *
 * The physics step is advanced only by [stepTick]. The main loop may pace itself with the wall
 * clock, but the simulation result depends solely on the number of ticks and the script.
 */
class DestructionDemoSimulation(
    private val publishEveryTicks: Long = PUBLISH_EVERY_TICKS,
    val origin: Vec3 = DEFAULT_ORIGIN,
    private val impactSchedule: List<ScriptedImpact> = DEFAULT_IMPACT_SCHEDULE,
    private val resetEveryTicks: Long = CYCLE_TICKS,
) : AutoCloseable {

    init {
        require(publishEveryTicks >= 1L) { "publishEveryTicks must be at least 1" }
        require(resetEveryTicks >= 1L) { "resetEveryTicks must be at least 1" }
        require(impactSchedule.all { it.tick in 0 until resetEveryTicks }) {
            "Every scripted impact must fall inside one reset cycle"
        }
    }

    private val world = JoltPhysicsWorld(
        JoltPhysicsConfig(
            gravity = Vec3(0f, -9.81f, 0f),
            maxBodies = MAX_BODIES,
            maxBodyPairs = MAX_BODY_PAIRS,
            maxContactConstraints = MAX_CONTACT_CONSTRAINTS,
            maxCollisionFilterSlots = 16,
        ),
    )
    val spec: BreakableAssemblySpec = JoltDestructionDemo.spec(origin)
    private val assembly = BreakableAssembly(world, spec, DEMO_DAMAGE_RULES)
    private val scene = DestructionDemoScene(spec)

    private var tick = 0L
    private var sequence = 0L
    private var closed = false

    private var lastImpactTick: Long? = null
    private var lastImpactPart: PartId? = null
    private var impactCount = 0
    private var eventCount = 0L
    private var resetCount = 0

    init {
        createGround()
    }

    val tickCount: Long
        get() = tick

    val partCount: Int
        get() = assembly.definition.parts.size

    /** Snapshot containing the authored initial poses; sequence zero is never published. */
    fun initialSnapshot(): RenderSnapshot =
        scene.snapshot(nextSequence(), tick, assembly.visualSnapshot())

    /**
     * Applies every scripted impact scheduled for the current tick, advances exactly one fixed
     * physics step and resets the assembly at the end of a cycle. Returns a render snapshot only
     * every [publishEveryTicks] ticks.
     */
    fun stepTick(): RenderSnapshot? {
        checkOpen()
        val cycleTick = tick % resetEveryTicks
        for (impact in impactSchedule) {
            if (impact.tick != cycleTick) continue
            apply(impact)
        }

        world.stepFixed()
        tick += 1L

        if (tick % resetEveryTicks == 0L) {
            assembly.reset(origin)
            resetCount += 1
        }
        eventCount += assembly.state.drainEvents().size

        if (tick % publishEveryTicks != 0L) {
            return null
        }
        return scene.snapshot(nextSequence(), tick, assembly.visualSnapshot())
    }

    fun diagnostics(): DestructionDemoDiagnostics {
        val attached = assembly.state.attachedPartCount
        return DestructionDemoDiagnostics(
            tick = tick,
            attachedPartCount = attached,
            detachedPartCount = partCount - attached,
            lastImpactTick = lastImpactTick,
            lastImpactPart = lastImpactPart,
            impactCount = impactCount,
            eventCount = eventCount,
            resetCount = resetCount,
            sequence = sequence,
        )
    }

    fun visualSnapshot(): AssemblyVisualSnapshot = assembly.visualSnapshot()

    fun isPartDetached(part: PartId): Boolean = assembly.state.isDetached(part)

    @Synchronized
    override fun close() {
        if (closed) {
            return
        }
        closed = true
        runCatching { assembly.close() }
        runCatching { world.close() }
    }

    private fun apply(impact: ScriptedImpact) {
        val bodyPoint = assembly.transformOf(impact.partId).position + IMPACT_POINT_OFFSET
        assembly.applyImpulse(impact.partId, impact.impulse, worldPoint = bodyPoint)
        lastImpactTick = tick
        lastImpactPart = impact.partId
        impactCount += 1
    }

    private fun createGround() {
        world.createBody(
            JoltBodyDef(
                shape = JoltShape.Box(GROUND_HALF_EXTENTS),
                type = JoltBodyType.STATIC,
                transform = PhysicsTransform3(Vec3(0f, -GROUND_HALF_EXTENTS.y, 0f)),
                material = PhysicsMaterial3(friction = 0.9f),
            ),
        )
    }

    private fun nextSequence(): Long {
        sequence += 1L
        return sequence
    }

    private fun checkOpen() {
        check(!closed) { "DestructionDemoSimulation is closed" }
    }

    /** One scripted impulse: a fixed tick, a fixed part and a fixed physical impulse. */
    data class ScriptedImpact(
        val tick: Long,
        val partId: PartId,
        val impulse: Vec3,
    ) {
        init {
            require(tick >= 0L) { "Impact tick must be non-negative" }
            require(!impulse.isZero()) { "Impact impulse must be non-zero" }
        }
    }

    companion object {
        /** 60 Hz physics, 30 Hz snapshots. */
        const val PUBLISH_EVERY_TICKS: Long = 2L

        /** One full script cycle: ten impacts and a reset at 11 s. */
        const val CYCLE_TICKS: Long = 660L

        /** Lowest part (a wheel) touches the ground at this assembly origin. */
        val DEFAULT_ORIGIN: Vec3 = Vec3(0f, 0.44f, 0f)

        val GROUND_HALF_EXTENTS: Vec3 = Vec3(8f, 0.1f, 8f)

        /**
         * Parent weight is reduced so a chain of part hits does not destroy the chassis before
         * the final scripted chassis impact; the demo still shows the full detach lifecycle.
         */
        val DEMO_DAMAGE_RULES: DamageRules = DamageRules(
            parentWeight = 0.05f,
            childWeight = 0.05f,
            deformationPerDamage = 0.02f,
        )

        /**
         * Deterministic impact script. Each impulse is large enough to detach the target part but
         * small enough that parts detach one at a time; the final chassis hit ends the assembly.
         */
        val DEFAULT_IMPACT_SCHEDULE: List<ScriptedImpact> = listOf(
            ScriptedImpact(30L, PartId("hood"), Vec3(0f, 30f, 250f)),
            ScriptedImpact(90L, PartId("bumper-front"), Vec3(0f, 20f, 250f)),
            ScriptedImpact(150L, PartId("door-left"), Vec3(-250f, 20f, 0f)),
            ScriptedImpact(210L, PartId("door-right"), Vec3(250f, 20f, 0f)),
            ScriptedImpact(270L, PartId("wheel-front-left"), Vec3(-220f, 120f, 0f)),
            ScriptedImpact(330L, PartId("wheel-front-right"), Vec3(220f, 120f, 0f)),
            ScriptedImpact(390L, PartId("glass"), Vec3(0f, 200f, 180f)),
            ScriptedImpact(450L, PartId("engine"), Vec3(0f, 120f, 400f)),
            ScriptedImpact(510L, PartId("bumper-rear"), Vec3(0f, 20f, -250f)),
            ScriptedImpact(570L, PartId("chassis"), Vec3(0f, 1200f, 0f)),
        )

        private val IMPACT_POINT_OFFSET = Vec3(0f, 0.1f, 0f)

        private const val MAX_BODIES = 64
        private const val MAX_BODY_PAIRS = 512
        private const val MAX_CONTACT_CONSTRAINTS = 512
    }
}

/** Stable, render-agnostic diagnostics for logs and tests. */
data class DestructionDemoDiagnostics(
    val tick: Long,
    val attachedPartCount: Int,
    val detachedPartCount: Int,
    val lastImpactTick: Long?,
    val lastImpactPart: PartId?,
    val impactCount: Int,
    val eventCount: Long,
    val resetCount: Int,
    val sequence: Long,
)
