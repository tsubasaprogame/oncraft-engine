package org.oncraft.ecs

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

internal data class Position(val x: Int, val y: Int = 0)
internal data class Velocity(val dx: Int, val dy: Int = 0)
internal class Health(val value: Int)
internal data class Tag(val value: String)

internal val positionKey = ComponentKey.of<Position>()
internal val velocityKey = ComponentKey.of<Velocity>()
internal val healthKey = ComponentKey.of<Health>()
internal val tagKey = ComponentKey.of<Tag>()

internal fun assertEcsError(expected: EcsErrorCode, block: () -> Unit) {
    val error = assertFailsWith<EcsException> { block() }
    assertEquals(expected, error.code, error.message)
}
