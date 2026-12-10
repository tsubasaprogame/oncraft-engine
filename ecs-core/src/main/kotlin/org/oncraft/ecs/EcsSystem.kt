package org.oncraft.ecs

/**
 * Per-tick view handed to an [EcsSystem].
 *
 * [tick] is supplied by the host loop and is the only clock the ECS sees.
 * [world] is mutable: systems may add or remove components directly, but
 * structural changes that must wait for the boundary go through [commands].
 */
class EcsFrame(
    val world: EcsWorld,
    val commands: EcsCommands,
    val tick: Long,
)

/**
 * One named ECS system.
 *
 * Systems have no priority of their own: [EcsSchedule] runs them in registration
 * order. The same id cannot be registered twice in one schedule.
 */
class EcsSystem(
    val id: String,
    val action: (EcsFrame) -> Unit,
) {
    init {
        if (id.isBlank()) {
            throw EcsException(EcsErrorCode.INVALID_SYSTEM, "ECS system id must not be blank")
        }
    }
}

/**
 * Ordered, single-threaded list of [EcsSystem]s.
 *
 * Registration order is execution order. The schedule freezes on the first
 * [EcsRunner.step], so a running world cannot silently gain systems between
 * ticks.
 */
class EcsSchedule {
    private val entries = ArrayList<EcsSystem>()
    private var frozen = false

    /** Number of registered systems. */
    val size: Int get() = entries.size

    /** True after the schedule has been used for a step. */
    val isFrozen: Boolean get() = frozen

    /** Registers a system by id and action; returns this schedule. */
    fun add(id: String, action: (EcsFrame) -> Unit): EcsSchedule =
        add(EcsSystem(id, action))

    /**
     * Registers [system]; ids must be unique.
     *
     * @throws EcsException [EcsErrorCode.DUPLICATE_SYSTEM] when [system] id is
     *   already present.
     * @throws EcsException [EcsErrorCode.INVALID_SYSTEM] when the schedule is
     *   frozen.
     */
    fun add(system: EcsSystem): EcsSchedule {
        if (frozen) {
            throw EcsException(
                EcsErrorCode.INVALID_SYSTEM,
                "EcsSchedule is frozen after the first step",
            )
        }
        if (entries.any { it.id == system.id }) {
            throw EcsException(
                EcsErrorCode.DUPLICATE_SYSTEM,
                "Duplicate ECS system id '${system.id}'",
            )
        }
        entries += system
        return this
    }

    /** Detached snapshot in execution (registration) order. */
    fun systems(): List<EcsSystem> = entries.toList()

    internal fun freeze() {
        frozen = true
    }
}
