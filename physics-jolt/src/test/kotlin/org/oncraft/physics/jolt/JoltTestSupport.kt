package org.oncraft.physics.jolt

import org.junit.jupiter.api.Assumptions

internal fun assumeJoltAvailable(): JoltAvailability {
    val availability = JoltRuntime.availability()
    Assumptions.assumeTrue(
        availability.available,
        "Jolt Physics is unavailable: ${availability.reason}",
    )
    return availability
}

internal fun JoltPhysicsWorld.destroyAll(vararg ids: BodyId) {
    ids.forEach { id ->
        if (isAlive(id)) {
            destroyBody(id)
        }
    }
}
