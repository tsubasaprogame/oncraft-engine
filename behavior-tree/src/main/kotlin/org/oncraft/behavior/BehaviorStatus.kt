package org.oncraft.behavior

/**
 * Outcome of one node tick.
 *
 * [RUNNING] means "not finished yet": the branch is retained and will be resumed according to the
 * parent composite's running policy. There is no implicit fourth state, no timeout and no clock.
 */
enum class BehaviorStatus {
    SUCCESS,
    FAILURE,
    RUNNING,
}
