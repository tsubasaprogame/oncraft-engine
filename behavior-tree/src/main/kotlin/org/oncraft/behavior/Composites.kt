package org.oncraft.behavior

/** How a [Sequence] or [Selector] treats a child that returned [BehaviorStatus.RUNNING]. */
enum class RunningPolicy {
    /**
     * Keep the running child's index and resume from it on the next tick, without re-ticks of
     * children that already succeeded.
     */
    RESUME,

    /**
     * Start again from the first child on every tick. A child that was running is reset (aborted)
     * before the new pass, so it can be re-entered from a clean state.
     */
    RESTART,
}

/**
 * Ticks children in order until one fails, one runs, or all succeed.
 *
 * The children list is copied at construction and must not be empty. Evaluation is sequential and
 * deterministic. [runningPolicy] controls what happens when a child returns [RUNNING]:
 *
 * - [RunningPolicy.RESUME] (default): the next tick resumes at that child; earlier children are not
 *   re-ticked. If the child then succeeds, evaluation continues with the following child in the
 *   same tick.
 * - [RunningPolicy.RESTART]: the running child is reset at the start of the next tick and the
 *   sequence begins again at index `0`.
 *
 * A terminal result clears the saved running index. [reset] clears the index and resets every child.
 */
class Sequence(
    id: String,
    description: String = "",
    children: List<BehaviorNode>,
    val runningPolicy: RunningPolicy = RunningPolicy.RESUME,
) : CompositeNode(id, description, children) {
    private var runningIndex = -1

    override fun doTick(context: BehaviorContext): BehaviorStatus {
        var index: Int
        if (runningPolicy == RunningPolicy.RESUME && runningIndex >= 0) {
            index = runningIndex
        } else {
            abortRunningChild()
            index = 0
        }

        while (index < children.size) {
            when (children[index].tick(context)) {
                BehaviorStatus.SUCCESS -> index += 1
                BehaviorStatus.FAILURE -> {
                    runningIndex = -1
                    return BehaviorStatus.FAILURE
                }
                BehaviorStatus.RUNNING -> {
                    runningIndex = index
                    return BehaviorStatus.RUNNING
                }
            }
        }

        runningIndex = -1
        return BehaviorStatus.SUCCESS
    }

    override fun reset() {
        runningIndex = -1
        children.forEach { it.reset() }
    }

    private fun abortRunningChild() {
        if (runningIndex >= 0) {
            children[runningIndex].reset()
            runningIndex = -1
        }
    }
}

/**
 * Ticks children in order until one succeeds, one runs, or all fail.
 *
 * [runningPolicy] has the same meaning as for [Sequence], with success and failure exchanged:
 * [RunningPolicy.RESUME] resumes at the running child, while [RunningPolicy.RESTART] resets it and
 * starts again at index `0` on the next tick.
 *
 * A terminal result clears the saved running index. [reset] clears the index and resets every child.
 */
class Selector(
    id: String,
    description: String = "",
    children: List<BehaviorNode>,
    val runningPolicy: RunningPolicy = RunningPolicy.RESUME,
) : CompositeNode(id, description, children) {
    private var runningIndex = -1

    override fun doTick(context: BehaviorContext): BehaviorStatus {
        var index: Int
        if (runningPolicy == RunningPolicy.RESUME && runningIndex >= 0) {
            index = runningIndex
        } else {
            abortRunningChild()
            index = 0
        }

        while (index < children.size) {
            when (children[index].tick(context)) {
                BehaviorStatus.FAILURE -> index += 1
                BehaviorStatus.SUCCESS -> {
                    runningIndex = -1
                    return BehaviorStatus.SUCCESS
                }
                BehaviorStatus.RUNNING -> {
                    runningIndex = index
                    return BehaviorStatus.RUNNING
                }
            }
        }

        runningIndex = -1
        return BehaviorStatus.FAILURE
    }

    override fun reset() {
        runningIndex = -1
        children.forEach { it.reset() }
    }

    private fun abortRunningChild() {
        if (runningIndex >= 0) {
            children[runningIndex].reset()
            runningIndex = -1
        }
    }
}

/**
 * Ticks all unfinished children in ascending index order and aggregates their results.
 *
 * A child that completed with `SUCCESS` or `FAILURE` is not re-ticked until the parallel itself
 * finishes; a child that returned [BehaviorStatus.RUNNING] is ticked again on the next pass. After
 * a pass:
 *
 * 1. `failures >= failureThreshold` -> [BehaviorStatus.FAILURE];
 * 2. `successes >= successThreshold` -> [BehaviorStatus.SUCCESS];
 * 3. otherwise, if any child is still running -> [BehaviorStatus.RUNNING];
 * 4. otherwise (all children finished but neither threshold was reached) -> [BehaviorStatus.FAILURE].
 *
 * When both thresholds can be reached in the same pass, failure wins; this precedence is fixed and
 * independent of child order. When a terminal result is reached, any still-running child is reset
 * (aborted), and the completion bookkeeping is cleared so the parallel can run again. Each threshold
 * must be in `1..children.size`.
 */
class Parallel(
    id: String,
    description: String = "",
    children: List<BehaviorNode>,
    val successThreshold: Int,
    val failureThreshold: Int,
) : CompositeNode(id, description, children) {
    private val lastStatus = arrayOfNulls<BehaviorStatus>(this.children.size)

    init {
        if (successThreshold !in 1..this.children.size) {
            throw BehaviorException(
                BehaviorErrorCode.INVALID_NODE,
                "Parallel node '$id' successThreshold must be in 1..${this.children.size}, " +
                    "got $successThreshold",
            )
        }
        if (failureThreshold !in 1..this.children.size) {
            throw BehaviorException(
                BehaviorErrorCode.INVALID_NODE,
                "Parallel node '$id' failureThreshold must be in 1..${this.children.size}, " +
                    "got $failureThreshold",
            )
        }
    }

    override fun doTick(context: BehaviorContext): BehaviorStatus {
        for (index in children.indices) {
            val previous = lastStatus[index]
            if (previous != null && previous != BehaviorStatus.RUNNING) continue
            lastStatus[index] = children[index].tick(context)
        }

        var successes = 0
        var failures = 0
        var running = 0
        for (status in lastStatus) {
            when (status) {
                BehaviorStatus.SUCCESS -> successes += 1
                BehaviorStatus.FAILURE -> failures += 1
                BehaviorStatus.RUNNING -> running += 1
                null -> running += 1
            }
        }

        if (failures >= failureThreshold) return finish(BehaviorStatus.FAILURE)
        if (successes >= successThreshold) return finish(BehaviorStatus.SUCCESS)
        if (running > 0) return BehaviorStatus.RUNNING
        return finish(BehaviorStatus.FAILURE)
    }

    override fun reset() {
        lastStatus.fill(null)
        children.forEach { it.reset() }
    }

    private fun finish(status: BehaviorStatus): BehaviorStatus {
        for (index in children.indices) {
            if (lastStatus[index] == BehaviorStatus.RUNNING) {
                children[index].reset()
            }
        }
        lastStatus.fill(null)
        return status
    }
}
