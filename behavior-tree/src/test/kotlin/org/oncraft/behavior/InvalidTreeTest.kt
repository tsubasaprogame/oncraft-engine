package org.oncraft.behavior

import kotlin.test.Test

class InvalidTreeTest {

    @Test
    fun `empty composites are rejected`() {
        assertBehaviorError(BehaviorErrorCode.INVALID_NODE) {
            Sequence("sequence", children = emptyList())
        }
        assertBehaviorError(BehaviorErrorCode.INVALID_NODE) {
            Selector("selector", children = emptyList())
        }
        assertBehaviorError(BehaviorErrorCode.INVALID_NODE) {
            Parallel(
                "parallel",
                children = emptyList(),
                successThreshold = 1,
                failureThreshold = 1,
            )
        }
    }

    @Test
    fun `blank node ids are rejected`() {
        assertBehaviorError(BehaviorErrorCode.INVALID_NODE) {
            ActionNode("   ") { BehaviorStatus.SUCCESS }
        }
        assertBehaviorError(BehaviorErrorCode.INVALID_NODE) {
            Sequence("", children = listOf(ActionNode("child") { BehaviorStatus.SUCCESS }))
        }
        assertBehaviorError(BehaviorErrorCode.INVALID_NODE) {
            Inverter(" ", child = ActionNode("child") { BehaviorStatus.SUCCESS })
        }
    }

    @Test
    fun `parallel thresholds must be inside the child range`() {
        val child = ActionNode("child") { BehaviorStatus.SUCCESS }

        assertBehaviorError(BehaviorErrorCode.INVALID_NODE) {
            Parallel("p", children = listOf(child), successThreshold = 0, failureThreshold = 1)
        }
        assertBehaviorError(BehaviorErrorCode.INVALID_NODE) {
            Parallel("p", children = listOf(child), successThreshold = 2, failureThreshold = 1)
        }
        assertBehaviorError(BehaviorErrorCode.INVALID_NODE) {
            Parallel("p", children = listOf(child), successThreshold = 1, failureThreshold = 0)
        }
        assertBehaviorError(BehaviorErrorCode.INVALID_NODE) {
            Parallel("p", children = listOf(child), successThreshold = 1, failureThreshold = 2)
        }
    }

    @Test
    fun `negative or zero decorator counts are rejected`() {
        val child = ActionNode("child") { BehaviorStatus.SUCCESS }

        assertBehaviorError(BehaviorErrorCode.INVALID_NODE) {
            Repeat("repeat", child = child, count = 0)
        }
        assertBehaviorError(BehaviorErrorCode.INVALID_NODE) {
            Repeat("repeat", child = child, count = -1)
        }
        assertBehaviorError(BehaviorErrorCode.INVALID_NODE) {
            Retry("retry", child = child, maxAttempts = 0)
        }
        assertBehaviorError(BehaviorErrorCode.INVALID_NODE) {
            Retry("retry", child = child, maxAttempts = -3)
        }
        assertBehaviorError(BehaviorErrorCode.INVALID_NODE) {
            Cooldown("cooldown", child = child, ticks = -1)
        }
        assertBehaviorError(BehaviorErrorCode.INVALID_NODE) {
            Timeout("timeout", child = child, ticks = 0)
        }
    }

    @Test
    fun `trace capacity must be positive`() {
        assertBehaviorError(BehaviorErrorCode.INVALID_NODE) {
            BehaviorTrace(capacity = 0)
        }
    }
}
