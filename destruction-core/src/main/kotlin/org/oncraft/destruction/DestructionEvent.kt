package org.oncraft.destruction

/** Event kinds emitted by [DestructionState]. */
enum class DestructionEventKind {
    DAMAGED,
    PART_DETACHED,
    DEFORMATION_CHANGED,
    ASSEMBLY_DESTROYED,
    REPAIRED,
}

/**
 * One entry of the stable FIFO destruction event log.
 *
 * [sequence] starts at zero and increases by one for every emitted event, so a drained list is
 * strictly monotonic. [partId] is `null` only for [DestructionEventKind.ASSEMBLY_DESTROYED].
 * [deformation] is the new accumulated proxy vector for
 * [DestructionEventKind.DEFORMATION_CHANGED].
 */
data class DestructionEvent(
    val sequence: Long,
    val kind: DestructionEventKind,
    val partId: PartId?,
    val amount: Float = 0f,
    val previousHealth: Float = 0f,
    val health: Float = 0f,
    val deformation: Vector3? = null,
    val detail: String? = null,
) {
    init {
        require(sequence >= 0L) { "Event sequence must be non-negative" }
        require(amount.isFinite() && amount >= 0f) { "Event amount must be finite and non-negative" }
        require(previousHealth.isFinite() && previousHealth >= 0f) {
            "Event previousHealth must be finite and non-negative"
        }
        require(health.isFinite() && health >= 0f) {
            "Event health must be finite and non-negative"
        }
        when (kind) {
            DestructionEventKind.ASSEMBLY_DESTROYED ->
                require(partId == null) { "Assembly events must not carry a part id" }

            else -> require(partId != null) { "${kind.name} events must carry a part id" }
        }
    }
}
