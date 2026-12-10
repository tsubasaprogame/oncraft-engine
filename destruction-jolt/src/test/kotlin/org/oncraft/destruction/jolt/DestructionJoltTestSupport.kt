package org.oncraft.destruction.jolt

import org.junit.jupiter.api.Assumptions
import org.oncraft.destruction.DamageType
import org.oncraft.destruction.DestructionEvent
import org.oncraft.destruction.Impact
import org.oncraft.destruction.PartId
import org.oncraft.destruction.Vector3
import org.oncraft.physics.jolt.JoltPhysicsConfig
import org.oncraft.physics.jolt.JoltPhysicsWorld
import org.oncraft.physics.jolt.JoltRuntime
import org.oncraft.physics.jolt.Vec3

internal fun assumeJoltAvailable() {
    val availability = JoltRuntime.availability()
    Assumptions.assumeTrue(
        availability.available,
        "Jolt Physics is unavailable: ${availability.reason}",
    )
}

internal fun zeroGravityWorld(): JoltPhysicsWorld = JoltPhysicsWorld(
    JoltPhysicsConfig(
        gravity = Vec3.ZERO,
        maxBodies = 64,
        maxBodyPairs = 256,
        maxContactConstraints = 256,
        maxCollisionFilterSlots = 16,
    ),
)

internal fun gravityWorld(): JoltPhysicsWorld = JoltPhysicsWorld(
    JoltPhysicsConfig(
        gravity = Vec3(0f, -9.81f, 0f),
        maxBodies = 64,
        maxBodyPairs = 256,
        maxContactConstraints = 256,
        maxCollisionFilterSlots = 16,
    ),
)

internal fun DestructionEvent.describe(): String =
    "seq=$sequence kind=$kind part=${partId?.name} amount=$amount health=$health"
