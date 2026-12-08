package org.oncraft.engine

/**
 * Marker for commands deferred while systems run.
 *
 * Engine core deliberately does not define concrete command payloads: game
 * modules provide their own implementations. The common [CommandQueue] only
 * guarantees stable FIFO order.
 */
interface EngineCommand

/**
 * Per-frame data shared by all scheduled systems.
 *
 * @property tick monotonic simulation tick supplied by the host loop.
 * @property commands deferred commands for this frame; the host drains them at
 *   a deterministic boundary (for example, before the [Phase.Command] phase of
 *   the next frame).
 */
class FrameContext(
    val tick: Long,
    val commands: CommandQueue = CommandQueue(),
)
