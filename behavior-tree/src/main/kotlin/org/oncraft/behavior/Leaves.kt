package org.oncraft.behavior

/**
 * Leaf that runs a synchronous action.
 *
 * The lambda returns the status directly, so an action can succeed, fail or report [RUNNING] and
 * be resumed on later ticks by its parent. The node itself is stateless; any state the action needs
 * belongs in the [Blackboard] or in the captured lambda, and must be deterministic.
 */
class ActionNode(
    id: String,
    description: String = "",
    private val action: (BehaviorContext) -> BehaviorStatus,
) : BaseNode(id, description) {
    override fun doTick(context: BehaviorContext): BehaviorStatus = action(context)
}

/**
 * Leaf that evaluates a synchronous predicate.
 *
 * `true` becomes [BehaviorStatus.SUCCESS], `false` becomes [BehaviorStatus.FAILURE]. Conditions are
 * the canonical way to read blackboard state before an action; they never return [RUNNING].
 */
class ConditionNode(
    id: String,
    description: String = "",
    private val predicate: (BehaviorContext) -> Boolean,
) : BaseNode(id, description) {
    override fun doTick(context: BehaviorContext): BehaviorStatus =
        if (predicate(context)) BehaviorStatus.SUCCESS else BehaviorStatus.FAILURE
}
