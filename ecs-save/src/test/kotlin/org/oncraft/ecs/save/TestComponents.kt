package org.oncraft.ecs.save

import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.oncraft.ecs.ComponentKey

internal data class Position(val x: Double, val y: Double)

internal data class Health(val current: Int, val max: Int)

internal data class Tag(val value: String)

internal data class Inventory(val items: List<String>)

internal val positionKey = ComponentKey.of<Position>()
internal val healthKey = ComponentKey.of<Health>()
internal val tagKey = ComponentKey.of<Tag>()
internal val inventoryKey = ComponentKey.of<Inventory>()
internal val velocityKey = ComponentKey.of<Velocity>()

internal data class Velocity(val dx: Double, val dy: Double)

internal val positionCodec = JacksonComponentCodec.of(positionKey)
internal val healthCodec = JacksonComponentCodec.of(healthKey)
internal val tagCodec = JacksonComponentCodec.of(tagKey)
internal val inventoryCodec = JacksonComponentCodec.of(inventoryKey)

internal fun referenceCodec(): EcsSnapshotCodec = EcsSnapshotCodec(
    EcsCodecRegistry.of(positionCodec, healthCodec, tagCodec, inventoryCodec),
)

internal fun assertSnapshotError(
    expected: EcsSnapshotErrorCode,
    block: () -> Unit,
): EcsSnapshotException {
    val error = assertFailsWith<EcsSnapshotException> { block() }
    assertEquals(expected, error.code, error.message)
    return error
}
