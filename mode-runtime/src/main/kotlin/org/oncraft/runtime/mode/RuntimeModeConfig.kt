package org.oncraft.runtime.mode

/**
 * Immutable configuration of one runtime mode.
 *
 * Cadence is expressed in host ticks only. There is no wall clock, elapsed-time
 * accumulator or platform scheduler in this module: the caller supplies the
 * tick, and the mode either runs or does not.
 *
 * @property tickEveryTicks cadence while the mode is the active mode; `1` means
 *   every host tick.
 * @property backgroundTickEveryTicks cadence while the mode is in the background,
 *   or `null` when a background mode should not simulate at all. Background
 *   cadence is independent of [tickEveryTicks].
 * @property ecsEnabled when true, the [ModeRuntime] owns a fresh `EcsWorld`,
 *   `EcsSchedule` and `EcsRunner`. When false, ECS accessors are `null` and
 *   [ModeRuntime.addSystem] is rejected.
 * @property renderPolicy gate for render-snapshot publication; see
 *   [RenderPolicy].
 * @property maxSubscriptions maximum number of simultaneously active
 *   event-bus subscriptions owned by this mode.
 * @property renderEveryTicks publication interval used by
 *   [RenderPolicy.THROTTLED].
 */
data class RuntimeModeConfig(
    val id: RuntimeModeId,
    val tickEveryTicks: Int = 1,
    val backgroundTickEveryTicks: Int? = null,
    val ecsEnabled: Boolean = true,
    val renderPolicy: RenderPolicy = RenderPolicy.FULL,
    val maxSubscriptions: Int = DEFAULT_MAX_SUBSCRIPTIONS,
    val renderEveryTicks: Int = DEFAULT_THROTTLED_RENDER_EVERY,
) {

    init {
        if (tickEveryTicks < 1) {
            throw ModeException(
                ModeErrorCode.INVALID_CONFIG,
                "Mode '$id' tickEveryTicks must be >= 1, got $tickEveryTicks",
            )
        }
        if (backgroundTickEveryTicks != null && backgroundTickEveryTicks < 1) {
            throw ModeException(
                ModeErrorCode.INVALID_CONFIG,
                "Mode '$id' backgroundTickEveryTicks must be null or >= 1, " +
                    "got $backgroundTickEveryTicks",
            )
        }
        if (maxSubscriptions < 1) {
            throw ModeException(
                ModeErrorCode.INVALID_CONFIG,
                "Mode '$id' maxSubscriptions must be >= 1, got $maxSubscriptions",
            )
        }
        if (renderEveryTicks < 1) {
            throw ModeException(
                ModeErrorCode.INVALID_CONFIG,
                "Mode '$id' renderEveryTicks must be >= 1, got $renderEveryTicks",
            )
        }
    }

    companion object {
        const val DEFAULT_MAX_SUBSCRIPTIONS: Int = 64
        const val DEFAULT_THROTTLED_RENDER_EVERY: Int = 4
    }
}
