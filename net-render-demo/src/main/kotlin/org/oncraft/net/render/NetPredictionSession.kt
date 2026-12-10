package org.oncraft.net.render

import org.oncraft.net.NetCommand
import org.oncraft.net.mode.NetworkWorldState
import org.oncraft.net.mode.PlayerWorldState
import org.oncraft.net.mode.WorldSnapshot
import org.oncraft.net.prediction.PredictedInput
import org.oncraft.net.prediction.PredictionConfig
import org.oncraft.net.prediction.PredictionEngine
import org.oncraft.net.prediction.ReconcileOutcome
import org.oncraft.net.prediction.ReconcileResult
import org.oncraft.net.prediction.RemoteInterpolationBuffer
import org.oncraft.net.prediction.RemoteInterpolationConfig
import java.util.ArrayDeque
import java.util.Locale

/**
 * Demo-side integration of [PredictionEngine] with the canonical `WorldSnapshot` stream.
 *
 * The session owns one prediction engine for [localPlayerId] and turns authoritative snapshots
 * into a merged world view:
 *
 * - the local player is the predicted state at [PredictionEngine.predictedTick];
 * - remote players are copied from the latest authoritative snapshot and never predicted, or
 *   interpolated from a bounded snapshot history when [RemoteInterpolationConfig] is supplied;
 * - players are sorted by id, so [NetRenderMapper] keeps its existing entity order, ids and
 *   colours.
 *
 * Snapshots are buffered by [delayTicks] to simulate latency. The first snapshot initialises the
 * prediction world immediately (a client cannot predict before it has any authoritative state);
 * every later snapshot is released once at least [delayTicks] newer snapshots have arrived. The
 * engine itself ignores duplicate and older snapshots, so reordered input is harmless.
 *
 * Everything here is caller-driven and deterministic: no socket, thread, wall clock or RNG. The
 * demo loop applies one local input frame per host tick and offers snapshots after each host tick.
 */
class NetPredictionSession(
    val localPlayerId: String,
    val delayTicks: Int = 0,
    config: PredictionConfig = PredictionConfig(),
    remoteInterpolation: RemoteInterpolationConfig? = null,
) {
    init {
        require(delayTicks in 0..config.maxReplayTicks) {
            "delayTicks must be in 0..${config.maxReplayTicks}, got $delayTicks"
        }
        require(delayTicks <= config.historyTicks) {
            "delayTicks must not exceed historyTicks=${config.historyTicks}, got $delayTicks"
        }
    }

    /** Prediction engine; exposed for tests and diagnostics. */
    val engine: PredictionEngine =
        PredictionEngine(localPlayerId, config, remoteInterpolation = remoteInterpolation)

    /** Remote interpolation buffer, or `null` when interpolation is disabled. */
    val interpolation: RemoteInterpolationBuffer? get() = engine.interpolation

    private val pending = ArrayDeque<WorldSnapshot>()
    private var latestAuthoritativeTick: Long = -1L
    private var latestRemotePlayers: List<PlayerWorldState> = emptyList()
    private var maxPositionError: Double = 0.0
    private var maxHeadingError: Double = 0.0
    private var finalPositionError: Double = 0.0
    private var reconciliations: Long = 0L

    val predictedTick: Long get() = engine.predictedTick

    val lastServerTick: Long get() = engine.lastServerTick

    /** True once the first snapshot initialised the prediction world. */
    val isInitialized: Boolean get() = engine.isInitialized

    /** Number of snapshots waiting for the configured delay. */
    val pendingSnapshotCount: Int get() = pending.size

    /** Largest measured local position error over every applied snapshot. */
    val maxObservedPositionError: Double get() = maxPositionError

    /** Largest measured local heading error over every applied snapshot. */
    val maxObservedHeadingError: Double get() = maxHeadingError

    /** Number of authoritative snapshots that actually changed the prediction state. */
    val reconciliationCount: Long get() = reconciliations

    /**
     * Applies one local input frame exactly once at the current predicted tick.
     *
     * Returns `null` while the engine has no local player yet (before the first snapshot or after
     * a snapshot without this player), so the caller can keep sending input to the host without
     * failing. Invalid commands still surface as an exception.
     */
    fun applyLocalInput(commands: List<NetCommand>): PredictedInput? {
        if (!engine.hasLocalPlayer) return null
        return engine.applyLocalInput(commands).getOrThrow()
    }

    /**
     * Offers one authoritative snapshot and returns every reconciliation the delay released.
     *
     * The first snapshot is applied immediately; later ones are buffered. A duplicate or older
     * snapshot reaches the engine unchanged and is reported as `IGNORED_DUPLICATE` / `IGNORED_OLD`
     * without changing the predicted state.
     */
    fun offer(snapshot: WorldSnapshot): List<ReconcileResult> {
        observe(snapshot)
        val results = ArrayList<ReconcileResult>(1)
        if (!engine.isInitialized) {
            results += reconcile(snapshot)
            return results
        }
        pending.addLast(snapshot)
        while (pending.size > delayTicks) {
            results += reconcile(pending.removeFirst())
        }
        return results
    }

    /** Applies every buffered snapshot immediately in arrival order; used at end of run/tests. */
    fun drainPending(): List<ReconcileResult> {
        val results = ArrayList<ReconcileResult>(pending.size)
        while (pending.isNotEmpty()) {
            results += reconcile(pending.removeFirst())
        }
        return results
    }

    /**
     * Drops all buffered snapshots and returns the prediction engine to its fresh state.
     *
     * A reconnect may reach a restarted host whose tick counter is lower than the one this session
     * already observed. Without a reset every new snapshot would be classified as old and the
     * render view would freeze. The next snapshot after [reset] initialises the world again.
     */
    fun reset() {
        pending.clear()
        latestAuthoritativeTick = -1L
        latestRemotePlayers = emptyList()
        maxPositionError = 0.0
        maxHeadingError = 0.0
        finalPositionError = 0.0
        reconciliations = 0L
        engine.reset()
    }

    /**
     * Merged render view: predicted local player at [predictedTick] plus remote players.
     *
     * Without interpolation remote players are copied from the newest authoritative snapshot, as
     * before. With interpolation they are sampled at [renderTick] (or the buffer's default
     * `latestRemoteTick - interpolationDelayTicks` when `null`). The local player always comes from
     * prediction and is never sampled from authoritative history.
     *
     * Returns `null` until a snapshot contains the local player, so the caller can publish the
     * plain authoritative view in the meantime.
     */
    fun mergedSnapshot(renderTick: Double? = null): WorldSnapshot? {
        val local = engine.localPlayerState() ?: return null
        if (interpolation != null) {
            val render = engine.renderState(renderTick)
            return NetworkWorldState(engine.predictedTick, render.players).toSnapshot().getOrThrow()
        }
        val players = ArrayList<PlayerWorldState>(latestRemotePlayers.size + 1)
        players.addAll(latestRemotePlayers)
        players.add(local)
        players.sortBy { it.playerId }
        return NetworkWorldState(engine.predictedTick, players).toSnapshot().getOrThrow()
    }

    /** Stable single-line diagnostics for the demo log and smoke summary. */
    fun diagnosticText(): String {
        val stats = engine.stats()
        return buildString {
            append(stats.toText())
            append(" maxPositionError=").append(metric(maxPositionError))
            append(" finalPositionError=").append(metric(finalPositionError))
            append(" maxHeadingError=").append(metric(maxHeadingError))
            append(" reconciliations=").append(reconciliations)
            append(" delayTicks=").append(delayTicks)
            append(" pendingSnapshots=").append(pending.size)
            append(" interpolation=").append(if (interpolation != null) "on" else "off")
            interpolation?.let { buffer ->
                append(" interpolationDelayTicks=").append(buffer.interpolationDelayTicks)
                append(" bufferedSnapshots=").append(buffer.bufferedSnapshotCount)
                append(" sampledRemoteTick=").append(metric(buffer.sampleTick() ?: 0.0))
                append(" remotePlayers=").append(buffer.playerCount)
                append(" ignoredRemoteSnapshots=").append(buffer.ignoredSnapshotCount)
            }
        }
    }

    private fun observe(snapshot: WorldSnapshot) {
        if (snapshot.tick <= latestAuthoritativeTick) return
        val state = NetworkWorldState.fromSnapshot(snapshot).getOrThrow()
        latestAuthoritativeTick = snapshot.tick
        latestRemotePlayers = state.players.filter { it.playerId != localPlayerId }
        // Feed the interpolation history as soon as a snapshot arrives, independently of the
        // prediction delay. Duplicate ticks fed later by reconcile are ignored by the buffer.
        interpolation?.observe(state.tick, state.players)
    }

    private fun reconcile(snapshot: WorldSnapshot): ReconcileResult {
        val result = engine.reconcile(snapshot).getOrThrow()
        if (result.outcome != ReconcileOutcome.IGNORED_DUPLICATE &&
            result.outcome != ReconcileOutcome.IGNORED_OLD
        ) {
            reconciliations += 1L
        }
        if (result.errorAvailable) {
            maxPositionError = maxOf(maxPositionError, result.positionError)
            maxHeadingError = maxOf(maxHeadingError, result.headingError)
            finalPositionError = result.positionError
        }
        return result
    }

    companion object {
        /** Largest delay accepted by the CLI; matches the default replay/history window. */
        const val MAX_DELAY_TICKS: Int = PredictionConfig.DEFAULT_MAX_REPLAY_TICKS

        private fun metric(value: Double): String {
            val rounded = StrictMath.rint(value * 1_000_000.0) / 1_000_000.0
            val safe = if (rounded == 0.0 || rounded == -0.0) 0.0 else rounded
            return String.format(Locale.ROOT, "%.6f", safe)
        }
    }
}
