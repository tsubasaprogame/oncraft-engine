package org.oncraft.behavior

/**
 * Inverts [SUCCESS] and [FAILURE]; [RUNNING] is passed through unchanged.
 *
 * This is the standard way to build "not" conditions without writing a custom predicate.
 */
class Inverter(
    id: String,
    description: String = "",
    child: BehaviorNode,
) : DecoratorNode(id, description, child) {
    override fun doTick(context: BehaviorContext): BehaviorStatus =
        when (child.tick(context)) {
            BehaviorStatus.SUCCESS -> BehaviorStatus.FAILURE
            BehaviorStatus.FAILURE -> BehaviorStatus.SUCCESS
            BehaviorStatus.RUNNING -> BehaviorStatus.RUNNING
        }
}

/** Converts the child's terminal failure to success; [RUNNING] is passed through. */
class AlwaysSucceed(
    id: String,
    description: String = "",
    child: BehaviorNode,
) : DecoratorNode(id, description, child) {
    override fun doTick(context: BehaviorContext): BehaviorStatus {
        val status = child.tick(context)
        return if (status == BehaviorStatus.RUNNING) BehaviorStatus.RUNNING else BehaviorStatus.SUCCESS
    }
}

/** Converts the child's terminal success to failure; [RUNNING] is passed through. */
class AlwaysFail(
    id: String,
    description: String = "",
    child: BehaviorNode,
) : DecoratorNode(id, description, child) {
    override fun doTick(context: BehaviorContext): BehaviorStatus {
        val status = child.tick(context)
        return if (status == BehaviorStatus.RUNNING) BehaviorStatus.RUNNING else BehaviorStatus.FAILURE
    }
}

/**
 * Ticks the child up to [count] times and succeeds only after [count] consecutive successful
 * completions.
 *
 * A child failure fails the repeat immediately and clears the progress. A [RUNNING] child keeps the
 * progress and resumes on the next tick. While the child keeps completing without `RUNNING`,
 * remaining iterations are attempted in the same tick; the loop is strictly bounded by [count].
 *
 * [count] must be positive ([BehaviorErrorCode.INVALID_NODE] otherwise).
 */
class Repeat(
    id: String,
    description: String = "",
    child: BehaviorNode,
    val count: Int,
) : DecoratorNode(id, description, child) {
    private var completed = 0

    init {
        if (count <= 0) {
            throw BehaviorException(
                BehaviorErrorCode.INVALID_NODE,
                "Repeat node '$id' count must be positive, got $count",
            )
        }
    }

    override fun doTick(context: BehaviorContext): BehaviorStatus {
        while (completed < count) {
            when (child.tick(context)) {
                BehaviorStatus.SUCCESS -> completed += 1
                BehaviorStatus.FAILURE -> {
                    completed = 0
                    return BehaviorStatus.FAILURE
                }
                BehaviorStatus.RUNNING -> return BehaviorStatus.RUNNING
            }
        }
        completed = 0
        return BehaviorStatus.SUCCESS
    }

    override fun reset() {
        completed = 0
        super.reset()
    }
}

/**
 * Ticks the child until it succeeds or [maxAttempts] consecutive failed completions were made.
 *
 * Each failed completion counts as one attempt; remaining attempts are retried immediately in the
 * same tick while the child keeps failing. A [RUNNING] child keeps the attempt count and resumes on
 * the next tick. [maxAttempts] must be positive ([BehaviorErrorCode.INVALID_NODE] otherwise).
 */
class Retry(
    id: String,
    description: String = "",
    child: BehaviorNode,
    val maxAttempts: Int,
) : DecoratorNode(id, description, child) {
    private var attempts = 0

    init {
        if (maxAttempts <= 0) {
            throw BehaviorException(
                BehaviorErrorCode.INVALID_NODE,
                "Retry node '$id' maxAttempts must be positive, got $maxAttempts",
            )
        }
    }

    override fun doTick(context: BehaviorContext): BehaviorStatus {
        while (attempts < maxAttempts) {
            when (child.tick(context)) {
                BehaviorStatus.SUCCESS -> {
                    attempts = 0
                    return BehaviorStatus.SUCCESS
                }
                BehaviorStatus.FAILURE -> attempts += 1
                BehaviorStatus.RUNNING -> return BehaviorStatus.RUNNING
            }
        }
        attempts = 0
        return BehaviorStatus.FAILURE
    }

    override fun reset() {
        attempts = 0
        super.reset()
    }
}

/**
 * Rate-limits the child using explicit tree ticks.
 *
 * The child is allowed at most once per [ticks] ticks. The first evaluation is always allowed. When
 * the child finishes (success or failure), the current [BehaviorContext.tick] is recorded; the next
 * attempt is blocked until `currentTick - lastTick >= ticks`. A blocked attempt returns
 * [BehaviorStatus.FAILURE] without ticking the child, so a selector can fall through to another
 * branch. A running child is never blocked and is resumed on every tick.
 *
 * `ticks == 0` means no limiting. Negative values are rejected. Cooldown state is cleared by
 * [reset], including an abort from a parent composite.
 */
class Cooldown(
    id: String,
    description: String = "",
    child: BehaviorNode,
    val ticks: Int,
) : DecoratorNode(id, description, child) {
    private var lastFinishedTick: Long? = null
    private var running = false

    init {
        if (ticks < 0) {
            throw BehaviorException(
                BehaviorErrorCode.INVALID_NODE,
                "Cooldown node '$id' ticks must be >= 0, got $ticks",
            )
        }
    }

    override fun doTick(context: BehaviorContext): BehaviorStatus {
        if (running) {
            val status = child.tick(context)
            if (status != BehaviorStatus.RUNNING) {
                running = false
                lastFinishedTick = context.tick
            }
            return status
        }

        val last = lastFinishedTick
        if (last != null && context.tick - last < ticks) {
            return BehaviorStatus.FAILURE
        }

        val status = child.tick(context)
        if (status == BehaviorStatus.RUNNING) {
            running = true
        } else {
            lastFinishedTick = context.tick
        }
        return status
    }

    override fun reset() {
        lastFinishedTick = null
        running = false
        super.reset()
    }
}

/**
 * Fails the branch after at most [ticks] ticks of a running child.
 *
 * The timer starts on the first tick and measures explicit tree ticks, never wall-clock time. The
 * child may run for [ticks] ticks; on the following tick the timeout aborts it (resets the child)
 * and returns [BehaviorStatus.FAILURE]. If the child finishes earlier, its status is returned and
 * the timer is cleared.
 *
 * [ticks] must be positive ([BehaviorErrorCode.INVALID_NODE] otherwise).
 */
class Timeout(
    id: String,
    description: String = "",
    child: BehaviorNode,
    val ticks: Int,
) : DecoratorNode(id, description, child) {
    private var startTick: Long? = null

    init {
        if (ticks <= 0) {
            throw BehaviorException(
                BehaviorErrorCode.INVALID_NODE,
                "Timeout node '$id' ticks must be positive, got $ticks",
            )
        }
    }

    override fun doTick(context: BehaviorContext): BehaviorStatus {
        val start = startTick ?: context.tick.also { startTick = it }

        if (context.tick - start >= ticks) {
            startTick = null
            child.reset()
            return BehaviorStatus.FAILURE
        }

        val status = child.tick(context)
        if (status != BehaviorStatus.RUNNING) {
            startTick = null
        }
        return status
    }

    override fun reset() {
        startTick = null
        super.reset()
    }
}

/**
 * Gates the child behind a synchronous predicate.
 *
 * When the predicate is `false`, a running child is aborted (reset) and the guard returns
 * [BehaviorStatus.FAILURE] without ticking the child. When `true`, the child is ticked normally.
 * Use a [ConditionNode] for a standalone check; use this decorator to protect a whole subtree.
 */
class Guard(
    id: String,
    description: String = "",
    child: BehaviorNode,
    private val predicate: (BehaviorContext) -> Boolean,
) : DecoratorNode(id, description, child) {
    private var active = false

    override fun doTick(context: BehaviorContext): BehaviorStatus {
        if (!predicate(context)) {
            if (active) {
                child.reset()
                active = false
            }
            return BehaviorStatus.FAILURE
        }

        val status = child.tick(context)
        active = status == BehaviorStatus.RUNNING
        return status
    }

    override fun reset() {
        active = false
        super.reset()
    }
}
