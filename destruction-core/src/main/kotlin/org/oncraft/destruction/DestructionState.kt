package org.oncraft.destruction

/**
 * Mutable damage, detach and deformation state of one assembly.
 *
 * **Threading:** this class is deliberately single-threaded and unsynchronised. Create it,
 * apply impacts and drain events from the same thread. It has no clock, no RNG and no hash-order
 * dependency; every iteration walks [PartGraph.orderedParts] or a sorted child list.
 *
 * **Lifecycle:** an impact whose target is already detached is a no-op and returns an empty
 * [ImpactResult]. Health never drops below zero. A part detaches when its health reaches zero.
 * When no attached part remains the state emits a single [DestructionEventKind.ASSEMBLY_DESTROYED]
 * event. [reset] reattaches every part, restores full health and clears deformation.
 */
class DestructionState(
    val assembly: AssemblyDefinition,
    val rules: DamageRules = DamageRules(),
) {
    val graph: PartGraph = assembly.graph()

    private val health = FloatArray(graph.orderedParts.size) { index ->
        graph.orderedParts[index].maxHealth
    }
    private val detached = BooleanArray(graph.orderedParts.size)
    private val deformation = Array(graph.orderedParts.size) { Vector3.ZERO }

    private val pendingEvents = ArrayDeque<DestructionEvent>()
    private var nextSequence = 0L
    private var attachedCount = graph.orderedParts.size
    private var destroyedEmitted = false

    val assemblyId: AssemblyId
        get() = assembly.id

    val isDestroyed: Boolean
        get() = attachedCount == 0

    val attachedPartCount: Int
        get() = attachedCount

    val pendingEventCount: Int
        get() = pendingEvents.size

    fun healthOf(id: PartId): Float = health[indexOf(id)]

    fun maxHealthOf(id: PartId): Float = graph.part(id).maxHealth

    fun isDetached(id: PartId): Boolean = detached[indexOf(id)]

    fun deformationOf(id: PartId): Vector3 = deformation[indexOf(id)]

    /**
     * Returns and clears the FIFO event queue. The returned list preserves emission order and
     * every entry has a strictly increasing [DestructionEvent.sequence].
     */
    fun drainEvents(): List<DestructionEvent> {
        val result = pendingEvents.toList()
        pendingEvents.clear()
        return result
    }

    fun snapshot(): DestructionSnapshot {
        val parts = graph.orderedParts
            .map { part ->
                val index = graph.indexOf(part.id)
                PartSnapshot(
                    id = part.id,
                    health = health[index],
                    maxHealth = part.maxHealth,
                    detached = detached[index],
                    deformation = deformation[index],
                )
            }
            .sortedBy { it.id.name }
        return DestructionSnapshot(assembly.id, isDestroyed, parts)
    }

    /** Applies an impact to [target], or to the nearest attached part when [target] is null. */
    fun applyImpact(impact: Impact, target: PartId? = null): ImpactResult {
        val resolved = target ?: impact.point?.let(::nearestAttachedPart)
            ?: throw IllegalArgumentException(
                "An impact needs an explicit target or a point to resolve the nearest part",
            )
        return applyImpact(resolved, impact)
    }

    /**
     * Applies [impact] to [target] and its immediate neighbours:
     * target at [DamageRules.targetWeight], parent at [DamageRules.parentWeight] and every
     * immediate child at [DamageRules.childWeight]. Multipliers and armor are applied per part.
     */
    fun applyImpact(target: PartId, impact: Impact): ImpactResult {
        require(graph.contains(target)) { "Unknown part id: ${target.name}" }
        val targetIndex = graph.indexOf(target)
        if (detached[targetIndex]) {
            return ImpactResult(target, 0f, emptyList(), emptyList(), isDestroyed)
        }

        val damagedParts = ArrayList<PartId>()
        val detachedParts = ArrayList<PartId>()
        var totalDamage = 0f

        // Distribution order is part of the deterministic event contract: target, parent, then
        // children in ascending id order. A local function avoids allocating a pair list per impact.
        fun applyShare(partId: PartId, weight: Float) {
            val index = graph.indexOf(partId)
            if (detached[index]) return
            val part = graph.part(partId)
            val raw = impact.energy * weight * rules.multiplierFor(part)
            val applied = (raw - part.armor).coerceAtLeast(0f)
            if (applied <= 0f) return

            val before = health[index]
            if (before <= 0f) return
            val after = (before - applied).coerceAtLeast(0f)
            val actual = before - after
            if (actual <= 0f) return

            health[index] = after
            totalDamage += actual
            damagedParts += partId
            emit(
                DestructionEventKind.DAMAGED,
                partId,
                amount = actual,
                previousHealth = before,
                health = after,
                detail = impact.source,
            )
            applyDeformation(partId, actual, impact)

            if (after <= 0f) {
                detach(partId, before, actual, detachedParts)
            }
        }

        applyShare(target, rules.targetWeight)
        graph.parentOf(target)?.let { applyShare(it, rules.parentWeight) }
        for (child in graph.childrenOf(target)) {
            applyShare(child, rules.childWeight)
        }

        emitDestroyedIfNeeded()
        return ImpactResult(
            target = target,
            totalDamage = totalDamage,
            damagedParts = damagedParts.toList(),
            detachedParts = detachedParts.toList(),
            assemblyDestroyed = isDestroyed,
        )
    }

    /**
     * Restores health to one attached part without exceeding its maximum. Detached parts cannot
     * be repaired; call [reset] to rebuild the assembly state. Plastic deformation is not
     * undone by repair. Returns the amount of health actually restored.
     */
    fun repair(partId: PartId, amount: Float): Float {
        require(amount.isFinite() && amount > 0f) {
            "Repair amount must be finite and positive"
        }
        val index = indexOf(partId)
        if (detached[index]) return 0f
        val before = health[index]
        val after = (before + amount).coerceAtMost(graph.part(partId).maxHealth)
        if (after <= before) return 0f
        health[index] = after
        emit(
            DestructionEventKind.REPAIRED,
            partId,
            amount = after - before,
            previousHealth = before,
            health = after,
        )
        return after - before
    }

    /** Restores every attached part to full health. Returns the total health restored. */
    fun repairAll(): Float {
        var total = 0f
        for (part in graph.orderedParts) {
            total += repair(part.id, part.maxHealth)
        }
        return total
    }

    /**
     * Restores full health, clears every detached flag and resets deformation. Emits one
     * [DestructionEventKind.REPAIRED] event per part whose state changed, in deterministic
     * order. The assembly-destroyed latch is cleared.
     */
    fun reset() {
        for (part in graph.orderedParts) {
            val index = graph.indexOf(part.id)
            val before = health[index]
            val wasDetached = detached[index]
            val hadDeformation = !deformation[index].isZero()
            health[index] = part.maxHealth
            detached[index] = false
            deformation[index] = Vector3.ZERO
            if (wasDetached || before != part.maxHealth || hadDeformation) {
                emit(
                    DestructionEventKind.REPAIRED,
                    part.id,
                    amount = (part.maxHealth - before).coerceAtLeast(0f),
                    previousHealth = before,
                    health = part.maxHealth,
                    detail = "reset",
                )
            }
        }
        attachedCount = graph.orderedParts.size
        destroyedEmitted = false
    }

    private fun applyDeformation(partId: PartId, damage: Float, impact: Impact) {
        val part = graph.part(partId)
        val limit = part.deformationLimit
        if (limit <= 0f || rules.deformationPerDamage <= 0f) return

        val delta = (damage * rules.deformationPerDamage).coerceAtMost(limit)
        if (delta <= 0f) return

        val direction = deformationDirection(part, impact)
        val index = graph.indexOf(partId)
        val before = deformation[index]
        val after = (before + direction * delta).limited(limit)
        if (after == before) return
        deformation[index] = after
        emit(
            DestructionEventKind.DEFORMATION_CHANGED,
            partId,
            previousHealth = health[index],
            health = health[index],
            deformation = after,
        )
    }

    private fun deformationDirection(part: PartDefinition, impact: Impact): Vector3 {
        impact.normal?.let { normal ->
            (-normal).normalizedOrNull()?.let { return it }
        }
        impact.point?.let { point ->
            (part.position - point).normalizedOrNull()?.let { return it }
        }
        return Vector3.UNIT_Z
    }

    private fun detach(
        partId: PartId,
        previousHealth: Float,
        causeDamage: Float,
        detachedNow: MutableList<PartId>,
    ) {
        val index = graph.indexOf(partId)
        if (detached[index]) return
        val before = previousHealth
        health[index] = 0f
        detached[index] = true
        attachedCount--
        detachedNow += partId
        emit(
            DestructionEventKind.PART_DETACHED,
            partId,
            previousHealth = before,
            health = 0f,
        )

        when (rules.cascadeMode) {
            CascadeMode.DETACH_DESCENDANTS -> {
                for (descendant in graph.descendantsOf(partId)) {
                    val descendantIndex = graph.indexOf(descendant)
                    if (detached[descendantIndex]) continue
                    val previous = health[descendantIndex]
                    health[descendantIndex] = 0f
                    detached[descendantIndex] = true
                    attachedCount--
                    detachedNow += descendant
                    emit(
                        DestructionEventKind.PART_DETACHED,
                        descendant,
                        previousHealth = previous,
                        health = 0f,
                        detail = "cascade",
                    )
                }
            }

            CascadeMode.INHERIT_DAMAGE -> {
                val inherited = causeDamage * rules.cascadeInheritFraction
                if (inherited > 0f) {
                    for (child in graph.childrenOf(partId)) {
                        applyInheritedDamage(child, inherited, detachedNow)
                    }
                }
            }
        }
    }

    private fun applyInheritedDamage(
        partId: PartId,
        rawDamage: Float,
        detachedNow: MutableList<PartId>,
    ) {
        val index = graph.indexOf(partId)
        if (detached[index]) return
        val part = graph.part(partId)
        val applied = (rawDamage - part.armor).coerceAtLeast(0f)
        if (applied <= 0f) return
        val before = health[index]
        if (before <= 0f) return
        val after = (before - applied).coerceAtLeast(0f)
        val actual = before - after
        if (actual <= 0f) return
        health[index] = after
        emit(
            DestructionEventKind.DAMAGED,
            partId,
            amount = actual,
            previousHealth = before,
            health = after,
            detail = "cascade",
        )
        if (after <= 0f) {
            detach(partId, before, actual, detachedNow)
        }
    }

    private fun nearestAttachedPart(point: Vector3): PartId {
        var bestId: PartId? = null
        var bestDistance = Float.MAX_VALUE
        for (index in graph.orderedParts.indices) {
            if (detached[index]) continue
            val part = graph.orderedParts[index]
            val distance = (part.position - point).lengthSquared()
            val better = distance < bestDistance ||
                (distance == bestDistance && (bestId == null || part.id < bestId))
            if (better) {
                bestDistance = distance
                bestId = part.id
            }
        }
        return bestId ?: throw IllegalStateException(
            "Cannot resolve an impact point: every part is detached",
        )
    }

    private fun emitDestroyedIfNeeded() {
        if (attachedCount == 0 && !destroyedEmitted) {
            destroyedEmitted = true
            emit(
                DestructionEventKind.ASSEMBLY_DESTROYED,
                partId = null,
                detail = "all parts detached",
            )
        }
    }

    private fun emit(
        kind: DestructionEventKind,
        partId: PartId?,
        amount: Float = 0f,
        previousHealth: Float = 0f,
        health: Float = 0f,
        deformation: Vector3? = null,
        detail: String? = null,
    ) {
        pendingEvents.addLast(
            DestructionEvent(
                sequence = nextSequence++,
                kind = kind,
                partId = partId,
                amount = amount,
                previousHealth = previousHealth,
                health = health,
                deformation = deformation,
                detail = detail,
            ),
        )
    }

    private fun indexOf(id: PartId): Int =
        graph.indexById[id] ?: throw IllegalArgumentException("Unknown part id: ${id.name}")
}
