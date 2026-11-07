package org.oncraft.physics

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.MessageDigest

fun main(args: Array<String>) {
    val steps = args.singleOrNull()?.toIntOrNull() ?: error("Expected exactly one step count")
    require(steps > 0) { "Step count must be positive" }
    val definitions = determinismDefinitions()
    val canonical = runDeterminismScenario(definitions, steps)
    val shuffled = runDeterminismScenario(lcgShuffle(definitions), steps)

    check(canonical.stateHash == shuffled.stateHash) { "State hash differs after shuffled insertion" }
    check(canonical.eventsHash == shuffled.eventsHash) { "Event hash differs after shuffled insertion" }
    check(canonical.impactCount > 0L) { "Scenario produced no impacts" }
    check(canonical.destroyedCount > 0L) { "Scenario produced no destruction event" }
    check(canonical.fragmentCount > 0L) { "Scenario produced no fragment event" }

    println("steps=$steps")
    println("canonicalStateHash=${canonical.stateHash}")
    println("shuffledStateHash=${shuffled.stateHash}")
    println("canonicalEventsHash=${canonical.eventsHash}")
    println("shuffledEventsHash=${shuffled.eventsHash}")
    println("impactCount=${canonical.impactCount}")
    println("destroyedCount=${canonical.destroyedCount}")
    println("fragmentCount=${canonical.fragmentCount}")
    println("javaVersion=${System.getProperty("java.version")}")
    println("vmName=${System.getProperty("java.vm.name")}")
    println("osArch=${System.getProperty("os.arch")}")
}

private data class DeterminismResult(
    val stateHash: String,
    val eventsHash: String,
    val impactCount: Long,
    val destroyedCount: Long,
    val fragmentCount: Long,
)

private fun runDeterminismScenario(definitions: List<BodyDef>, steps: Int): DeterminismResult {
    val world = PhysicsWorld()
    definitions.forEach(world::addBody)
    applyInitialImpulses(world)

    val stateDigest = MessageDigest.getInstance("SHA-256")
    val eventsDigest = MessageDigest.getInstance("SHA-256")
    updateStateHash(stateDigest, world)
    var impactCount = 0L
    var destroyedCount = 0L
    var fragmentCount = 0L

    for (step in 1..steps) {
        updateKinematicPose(world, step)
        if (step == LIFECYCLE_STEP) {
            requestDestructionAndFragments(world)
        }
        if (step % IMPULSE_INTERVAL == 0) {
            applyMaintenanceImpulses(world)
        }

        world.step()
        updateStateHash(stateDigest, world)
        for (event in world.drainEvents()) {
            updateEventHash(eventsDigest, event)
            when (event) {
                is Impact -> impactCount++
                is BodyDestroyed -> destroyedCount++
                is FragmentSpawned -> fragmentCount++
            }
        }
    }

    return DeterminismResult(
        stateHash = stateDigest.digest().toHex(),
        eventsHash = eventsDigest.digest().toHex(),
        impactCount = impactCount,
        destroyedCount = destroyedCount,
        fragmentCount = fragmentCount,
    )
}

private fun determinismDefinitions(): List<BodyDef> {
    val wallMaterial = PhysicsMaterial(friction = 0.1f, restitution = 0.8f)
    return listOf(
        BodyDef("wall-bottom", Box(7f, 0.25f), BodyType.STATIC, Transform(0f, -6f), wallMaterial),
        BodyDef("wall-top", Box(7f, 0.25f), BodyType.STATIC, Transform(0f, 6f), wallMaterial),
        BodyDef("wall-left", Box(0.25f, 6f), BodyType.STATIC, Transform(-7f, 0f), wallMaterial),
        BodyDef("wall-right", Box(0.25f, 6f), BodyType.STATIC, Transform(7f, 0f), wallMaterial),
        BodyDef(
            "a-circle",
            Circle(0.6f),
            transform = Transform(-3f, -2f),
            material = PhysicsMaterial(friction = 0.1f, restitution = 0.75f),
            motionMode = MotionMode.CONTINUOUS,
            linearDamping = 0.01f,
            angularDamping = 0.01f,
        ),
        BodyDef(
            "b-box",
            Box(0.7f, 0.45f),
            transform = Transform(0f, 2f, 0.2f),
            material = PhysicsMaterial(friction = 0.15f, restitution = 0.65f),
            linearDamping = 0.01f,
            angularDamping = 0.01f,
        ),
        BodyDef(
            "c-polygon",
            Polygon(listOf(Vec2(-0.7f, -0.5f), Vec2(0.7f, -0.4f), Vec2(0.1f, 0.8f))),
            transform = Transform(3f, -1f, -0.3f),
            material = PhysicsMaterial(friction = 0.1f, restitution = 0.7f),
            linearDamping = 0.01f,
            angularDamping = 0.01f,
        ),
        BodyDef(
            "d-source",
            Circle(0.5f),
            transform = Transform(0f, -3f),
            material = PhysicsMaterial(friction = 0.05f, restitution = 0.8f),
        ),
        BodyDef(
            "e-kinematic",
            Box(0.8f, 0.35f),
            BodyType.KINEMATIC,
            Transform(-2f, 0f),
            PhysicsMaterial(friction = 0.05f, restitution = 0.8f),
        ),
        BodyDef(
            "obstacle",
            Circle(0.8f),
            BodyType.STATIC,
            Transform(0f, 3f),
            PhysicsMaterial(friction = 0.1f, restitution = 0.8f),
        ),
    )
}

private fun applyInitialImpulses(world: PhysicsWorld) {
    for ((index, body) in world.bodies.filter { it.type == BodyType.DYNAMIC }.withIndex()) {
        val xDirection = if (index % 2 == 0) 1f else -1f
        world.applyImpulse(
            body.entityId,
            Vec2(body.mass * 3f * xDirection, body.mass * (2f + index * 0.25f)),
            Vec2(body.x, body.y + 0.1f),
        )
    }
}

private fun updateKinematicPose(world: PhysicsWorld, step: Int) {
    val phase = step % 240
    val offset = if (phase < 120) phase else 240 - phase
    world.setKinematicPose("e-kinematic", Transform(-2f + offset / 30f, 0f))
}

private fun requestDestructionAndFragments(world: PhysicsWorld) {
    world.destroyBody("d-source")
    world.spawnFragment(
        BodyDef(
            "fragment-a",
            Circle(0.25f),
            transform = Transform(-1f, -2f),
            material = PhysicsMaterial(friction = 0.05f, restitution = 0.8f),
            motionMode = MotionMode.CONTINUOUS,
        ),
        Vec2(-2f, 1f),
        3f,
    )
    world.spawnFragment(
        BodyDef(
            "fragment-b",
            Box(0.3f, 0.2f),
            transform = Transform(1f, -2f),
            material = PhysicsMaterial(friction = 0.05f, restitution = 0.8f),
        ),
        Vec2(2f, 1f),
        -2f,
    )
}

private fun applyMaintenanceImpulses(world: PhysicsWorld) {
    for ((index, body) in world.bodies.filter { it.type == BodyType.DYNAMIC }.withIndex()) {
        val direction = if (index % 2 == 0) 1f else -1f
        world.applyImpulse(
            body.entityId,
            Vec2(body.mass * 0.2f * direction, body.mass * 0.15f),
            Vec2(body.x + 0.05f, body.y),
        )
    }
}

private fun updateStateHash(digest: MessageDigest, world: PhysicsWorld) {
    val bytes = ByteArrayOutputStream()
    DataOutputStream(bytes).use { output ->
        output.writeLong(world.stepIndex)
        output.writeInt(world.bodies.size)
        for (body in world.bodies) {
            output.writeUTF(body.entityId)
            output.writeInt(body.type.ordinal)
            output.writeInt(body.motionMode.ordinal)
            output.writeShape(body.shape)
            output.writeFloatBits(body.material.density)
            output.writeFloatBits(body.material.friction)
            output.writeFloatBits(body.material.restitution)
            output.writeInt(body.filter.categoryBits)
            output.writeInt(body.filter.maskBits)
            output.writeFloatBits(body.linearDamping)
            output.writeFloatBits(body.angularDamping)
            output.writeFloatBits(body.mass)
            output.writeFloatBits(body.inertia)
            output.writeFloatBits(body.inverseMass)
            output.writeFloatBits(body.inverseInertia)
            output.writeFloatBits(body.x)
            output.writeFloatBits(body.y)
            output.writeFloatBits(body.angle)
            output.writeFloatBits(body.linearVelocity.x)
            output.writeFloatBits(body.linearVelocity.y)
            output.writeFloatBits(body.angularVelocity)
            output.writeFloatBits(body.aabb.minX)
            output.writeFloatBits(body.aabb.minY)
            output.writeFloatBits(body.aabb.maxX)
            output.writeFloatBits(body.aabb.maxY)
        }
    }
    digest.update(bytes.toByteArray())
}

private fun updateEventHash(digest: MessageDigest, event: PhysicsEvent) {
    val bytes = ByteArrayOutputStream()
    DataOutputStream(bytes).use { output ->
        when (event) {
            is Impact -> {
                output.writeInt(1)
                output.writeLong(event.stepIndex)
                output.writeUTF(event.firstEntityId)
                output.writeUTF(event.secondEntityId)
                output.writeFloatBits(event.position.x)
                output.writeFloatBits(event.position.y)
                output.writeFloatBits(event.normal.x)
                output.writeFloatBits(event.normal.y)
                output.writeFloatBits(event.normalImpulse)
                output.writeFloatBits(event.tangentImpulse)
            }
            is BodyDestroyed -> {
                output.writeInt(2)
                output.writeLong(event.stepIndex)
                output.writeUTF(event.entityId)
            }
            is FragmentSpawned -> {
                output.writeInt(3)
                output.writeLong(event.stepIndex)
                output.writeUTF(event.entityId)
            }
        }
    }
    digest.update(bytes.toByteArray())
}

private fun DataOutputStream.writeShape(shape: PhysicsShape) {
    when (shape) {
        is Circle -> {
            writeInt(1)
            writeFloatBits(shape.radius)
        }
        is Box -> {
            writeInt(2)
            writeFloatBits(shape.halfWidth)
            writeFloatBits(shape.halfHeight)
        }
        is Polygon -> {
            writeInt(3)
            writeInt(shape.vertices.size)
            for (vertex in shape.vertices) {
                writeFloatBits(vertex.x)
                writeFloatBits(vertex.y)
            }
        }
    }
}

private fun DataOutputStream.writeFloatBits(value: Float) {
    writeInt(value.toRawBits())
}

private fun ByteArray.toHex(): String {
    val result = StringBuilder(size * 2)
    for (byte in this) {
        val value = byte.toInt()
        result.append(HEX_DIGITS[(value ushr 4) and 0xf])
        result.append(HEX_DIGITS[value and 0xf])
    }
    return result.toString()
}

private fun lcgShuffle(definitions: List<BodyDef>): List<BodyDef> {
    val result = definitions.toMutableList()
    var state = 0x13579bdf
    for (index in result.lastIndex downTo 1) {
        state = state * 1664525 + 1013904223
        val other = (state and Int.MAX_VALUE) % (index + 1)
        val temporary = result[index]
        result[index] = result[other]
        result[other] = temporary
    }
    return result
}

private const val LIFECYCLE_STEP = 200
private const val IMPULSE_INTERVAL = 1800
private const val HEX_DIGITS = "0123456789abcdef"
