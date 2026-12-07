package org.oncraft.engine

/**
 * Ordered stages of one deterministic engine frame.
 *
 * Declaration order is execution order: [Schedule] sorts systems by
 * [ordinal] first, then by order and id. Moving a phase changes the whole
 * frame pipeline, so the order is part of the public contract.
 */
enum class Phase {
    Startup,
    Input,
    Command,
    Simulation,
    PostSimulation,
    Extraction,
    Shutdown,
}
