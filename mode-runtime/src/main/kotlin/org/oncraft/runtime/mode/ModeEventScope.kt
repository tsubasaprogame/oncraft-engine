package org.oncraft.runtime.mode

import org.oncraft.core.errors.Result
import org.oncraft.event.engine.InMemoryEventBus
import org.oncraft.event.model.EventBus
import org.oncraft.event.model.EventListener
import org.oncraft.event.model.GameEvent

/**
 * Mode-owned event routing surface.
 *
 * A scope has two destinations:
 *
 * - a private, mode-local [InMemoryEventBus] for listeners registered through
 *   [subscribe]. Only events published through this scope reach those listeners;
 *   events of another mode are never delivered to them;
 * - the host's global [EventBus], which receives the same event when the mode is
 *   active, so explicitly global listeners still observe gameplay events.
 *
 * Publication is gated by [isActiveProvider]. A background, suspended, paused or
 * closed mode returns `Result.Failure(ModeException(MODE_INACTIVE))` and neither
 * bus is touched. [close] releases the local subscribers and never calls
 * `clear()` on the global bus.
 *
 * This is deliberately not a replacement for `:event`; it is a lifetime and
 * routing boundary around the existing bus.
 */
class ModeEventScope internal constructor(
    val mode: RuntimeModeId,
    private val globalBus: EventBus,
    private val isActiveProvider: () -> Boolean,
) : AutoCloseable {

    private val localBus = InMemoryEventBus()
    private var closed = false
    private var published = 0L

    /** Number of scoped publications accepted while the mode was active. */
    val eventsPublished: Long get() = published

    /** Number of active listeners owned by this mode. */
    fun subscriberCount(): Int = localBus.subscriberCount()

    /** Registers a listener for all events on the mode-local bus. */
    fun subscribe(listener: EventListener): () -> Unit {
        ensureOpen()
        return localBus.subscribe(listener)
    }

    /**
     * Registers a listener for [typeName] on the mode-local bus.
     *
     * @throws ModeException [ModeErrorCode.INVALID_CONFIG] when [typeName] is
     *   blank.
     */
    fun subscribe(typeName: String, listener: EventListener): () -> Unit {
        ensureOpen()
        if (typeName.isBlank()) {
            throw ModeException(
                ModeErrorCode.INVALID_CONFIG,
                "Event type name must not be blank for mode '$mode'",
            )
        }
        return localBus.subscribe(typeName, listener)
    }

    /**
     * Publishes [event] to mode-local listeners and, when the mode is active, to
     * the global bus.
     *
     * Local delivery happens first so a mode sees its own event even if a global
     * listener fails. The first failure is returned after both deliveries were
     * attempted.
     */
    fun publish(event: GameEvent): Result<Unit> {
        ensureOpen()
        if (!isActiveProvider()) {
            return Result.Failure(
                ModeException(
                    ModeErrorCode.MODE_INACTIVE,
                    "Mode '$mode' is not active; event '${event.eventId}' was not published",
                ),
            )
        }
        published++
        val local = localBus.publish(event)
        val global = globalBus.publish(event)
        return when {
            local is Result.Failure -> local
            global is Result.Failure -> global
            else -> Result.Success(Unit)
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        localBus.clear()
    }

    private fun ensureOpen() {
        if (closed) {
            throw ModeException(
                ModeErrorCode.MODE_CLOSED,
                "Event scope for mode '$mode' is closed",
            )
        }
    }
}
