package org.oncraft.runtime.mode

import org.oncraft.ecs.ComponentKey
import org.oncraft.ecs.EcsFrame
import org.oncraft.ecs.EntityId
import org.oncraft.event.model.GameSavedEvent
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

internal data class Counter(var value: Int)

internal val counterKey = ComponentKey.of<Counter>()

internal fun ModeRuntime.installCounter(systemId: String = "counter"): EntityId {
    val ecsWorld = assertNotNull(world, "ECS is disabled for ${this.id}")
    val entity = ecsWorld.create()
    ecsWorld.add(entity, counterKey, Counter(0))
    addSystem(systemId) { frame: EcsFrame ->
        val current = frame.world.require(entity, counterKey)
        frame.world.add(entity, counterKey, Counter(current.value + 1))
    }
    return entity
}

internal fun ModeRuntime.counter(entity: EntityId): Int =
    assertNotNull(world, "ECS is disabled for $id").require(entity, counterKey).value

/** `system.game_saved` is mapped by `InMemoryEventBus`, so listeners are filtered. */
internal const val TEST_EVENT_TYPE: String = "system.game_saved"

internal fun worldEvent(eventId: String, tick: Long = 0L): GameSavedEvent =
    GameSavedEvent(
        eventId = eventId,
        timestampMs = tick,
        slot = "test-slot",
    )

internal fun assertModeError(expected: ModeErrorCode, block: () -> Unit) {
    val error = assertFailsWith<ModeException> { block() }
    assertEquals(expected, error.code, error.message)
}

internal fun assertFailureCode(expected: ModeErrorCode, block: () -> org.oncraft.core.errors.Result<Unit>) {
    val result = block()
    assertTrue(result is org.oncraft.core.errors.Result.Failure, "expected failure, got $result")
    val error = result.error
    assertTrue(error is ModeException, "expected ModeException, got $error")
    assertEquals(expected, error.code, error.message)
}
