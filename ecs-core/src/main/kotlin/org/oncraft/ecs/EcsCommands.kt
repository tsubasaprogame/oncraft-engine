package org.oncraft.ecs

import java.util.ArrayDeque

/**
 * FIFO buffer of deferred structural commands.
 *
 * Systems enqueue create/destroy/add/remove operations here instead of
 * mutating the entity table mid-walk. Commands are applied in insertion order
 * by [EcsWorld.flush] or [EcsRunner], at an explicit deterministic boundary.
 *
 * ## Reserved entities
 *
 * [spawn] reserves a deterministic [EntityId] immediately and enqueues its
 * create command. The handle can be used by later commands in the same buffer
 * (`add`, `remove`, `destroy`), but [EcsWorld.isAlive] returns `false` until
 * the create command is applied. This makes ids usable without making the
 * entity visible before the boundary.
 *
 * ## Failure semantics
 *
 * Applying stops at the first failing command and rethrows its [EcsException];
 * commands that were already applied stay applied, and the failing command
 * plus the rest remain pending. Destroying a dead or stale entity is an
 * intentional no-op (idempotent). Adding or removing a component on a dead
 * entity throws [EcsErrorCode.DEAD_ENTITY].
 *
 * A buffer is bound to exactly one world. [clear] is required if a buffer with
 * pending spawns is abandoned without flushing; it releases reservations.
 */
class EcsCommands(
    val world: EcsWorld,
) {
    private val pending = ArrayDeque<PendingCommand>()

    /** Number of commands waiting for the next flush. */
    val pendingCount: Int get() = pending.size

    val isEmpty: Boolean get() = pending.isEmpty()

    /**
     * Reserves an entity id and queues its creation.
     *
     * The id is final: after flush it addresses the created entity, unless a
     * later command in the same buffer destroys it. Before flush it is not
     * alive but is already a valid command target.
     */
    fun spawn(): EntityId {
        val entity = world.reserve()
        pending.addLast(PendingCommand.Create(entity))
        return entity
    }

    /** Queues [entity] for destruction; a dead target is a no-op at flush. */
    fun destroy(entity: EntityId) {
        pending.addLast(PendingCommand.Destroy(entity))
    }

    /**
     * Queues add-or-replace of [component] under [key].
     *
     * The runtime type is validated eagerly. The entity is validated at flush,
     * because earlier commands in the buffer may still create it.
     */
    fun <T : Any> add(entity: EntityId, key: ComponentKey<T>, component: T) {
        if (!key.type.java.isInstance(component)) {
            throw EcsException(
                EcsErrorCode.INVALID_COMPONENT,
                "Component for key '${key.name}' must be ${key.type.java.name}, " +
                    "got ${component.javaClass.name}",
            )
        }
        pending.addLast(PendingCommand.Add(entity, key, component))
    }

    /** Queues removal of the component under [key]. */
    fun <T : Any> remove(entity: EntityId, key: ComponentKey<T>) {
        pending.addLast(PendingCommand.Remove(entity, key))
    }

    /** Discards every pending command and releases abandoned spawns. */
    fun clear() {
        while (pending.isNotEmpty()) {
            val command = pending.removeFirst()
            if (command is PendingCommand.Create) {
                world.cancelReservation(command.entity)
            }
        }
    }

    /**
     * Applies pending commands in FIFO order.
     *
     * @return number of applied commands.
     * @throws EcsException from the first failing command; already applied
     *   commands are not rolled back.
     */
    fun apply(): Int = world.flush(this)

    internal fun applyPending(): Int {
        var applied = 0
        while (pending.isNotEmpty()) {
            val command = pending.removeFirst()
            try {
                applyOne(command)
            } catch (error: Throwable) {
                pending.addFirst(command)
                throw error
            }
            applied++
        }
        return applied
    }

    private fun applyOne(command: PendingCommand) {
        when (command) {
            is PendingCommand.Create -> world.commitReservation(command.entity)
            is PendingCommand.Destroy -> {
                world.destroy(command.entity)
            }
            is PendingCommand.Add -> {
                world.addUnchecked(command.entity, command.key, command.component)
            }
            is PendingCommand.Remove -> {
                world.removeUnchecked(command.entity, command.key)
            }
        }
    }

    private sealed interface PendingCommand {
        class Create(val entity: EntityId) : PendingCommand
        class Destroy(val entity: EntityId) : PendingCommand
        class Add(
            val entity: EntityId,
            val key: ComponentKey<*>,
            val component: Any,
        ) : PendingCommand

        class Remove(
            val entity: EntityId,
            val key: ComponentKey<*>,
        ) : PendingCommand
    }
}
