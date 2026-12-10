package org.oncraft.race.rules

/** Lifecycle of one race session. Transitions are one-way: COUNTDOWN -> RACING -> FINISHED. */
enum class RacePhase {
    COUNTDOWN,
    RACING,
    FINISHED,
}
