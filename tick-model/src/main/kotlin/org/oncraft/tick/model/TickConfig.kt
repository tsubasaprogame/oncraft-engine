package org.oncraft.tick.model

/**
 * Fixed rates for simulation loop vs render loop.
 *
 * LOGIC_HZ is the deterministic simulation rate.
 * RENDER_FPS is the Compose repaint rate (UI, interpolation).
 *
 * At 60 FPS render + 30 Hz logic -> 2 render frames per logic tick.
 * Raised from 20 Hz to 30 Hz for combat density headroom.
 * See docs/TD-15-design.md.
 */
object TickConfig {
    /** Logic (simulation) ticks per real second. Fixed for determinism. */
    const val LOGIC_HZ: Int = 30

    /** Millis between logic ticks (floor). 1000/30 = 33. */
    const val LOGIC_INTERVAL_MS: Long = 1000L / LOGIC_HZ

    /** Nanos between logic ticks. Used for renderAlpha. */
    const val LOGIC_INTERVAL_NANOS: Long = LOGIC_INTERVAL_MS * 1_000_000L

    /** Compose render target FPS. Not a limit, a target. */
    const val RENDER_FPS: Int = 60
}
