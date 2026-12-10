package org.oncraft.net.prediction

import org.oncraft.net.mode.NetworkWorld
import org.oncraft.net.mode.PlayerWorldState
import java.util.TreeMap
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Tuning for deterministic remote-player interpolation.
 *
 * [interpolationDelayTicks] is how far behind the newest authoritative tick the caller normally
 * samples. It gives the buffer a later snapshot to interpolate towards. [maxSnapshots] bounds the
 * history retained per remote player.
 */
data class RemoteInterpolationConfig(
    val interpolationDelayTicks: Int = DEFAULT_INTERPOLATION_DELAY_TICKS,
    val maxSnapshots: Int = DEFAULT_MAX_SNAPSHOTS,
) {
    init {
        require(interpolationDelayTicks in 0..MAX_INTERPOLATION_DELAY_TICKS) {
            "interpolationDelayTicks must be in 0..$MAX_INTERPOLATION_DELAY_TICKS, " +
                "got $interpolationDelayTicks"
        }
        require(maxSnapshots in 1..MAX_SNAPSHOTS) {
            "maxSnapshots must be in 1..$MAX_SNAPSHOTS, got $maxSnapshots"
        }
    }

    companion object {
        const val DEFAULT_INTERPOLATION_DELAY_TICKS: Int = 2
        const val DEFAULT_MAX_SNAPSHOTS: Int = 120
        const val MAX_INTERPOLATION_DELAY_TICKS: Int = 1_000
        const val MAX_SNAPSHOTS: Int = 10_000
    }
}

/** One authoritative remote-player sample retained by [RemoteInterpolationBuffer]. */
data class RemoteSnapshot(
    val playerId: String,
    val tick: Long,
    val x: Double,
    val y: Double,
    val vx: Double,
    val vy: Double,
    val heading: Double,
) {
    init {
        require(tick >= 0L) { "RemoteSnapshot tick must be non-negative, got $tick" }
        require(x.isFinite() && y.isFinite() && vx.isFinite() && vy.isFinite()) {
            "RemoteSnapshot position and velocity must be finite"
        }
        require(heading.isFinite()) { "RemoteSnapshot heading must be finite" }
    }
}

/**
 * Result of sampling one remote player at a caller-chosen render tick.
 *
 * [fromTick]/[toTick] identify the authoritative snapshots used and [alpha] is the interpolation
 * fraction in `[0, 1]`. [clamped] is true when [renderTick] was before the oldest or after the
 * newest retained snapshot, in which case the corresponding sample is returned unchanged.
 */
data class InterpolatedRemotePlayer(
    val playerId: String,
    val renderTick: Double,
    val fromTick: Long,
    val toTick: Long,
    val alpha: Double,
    val clamped: Boolean,
    val x: Double,
    val y: Double,
    val vx: Double,
    val vy: Double,
    val heading: Double,
) {
    /** Display value; pending controls are always `0.0` because the wire snapshot has none. */
    fun toPlayerWorldState(): PlayerWorldState = PlayerWorldState(
        playerId = playerId,
        x = x,
        y = y,
        vx = vx,
        vy = vy,
        heading = heading,
    )
}

/**
 * Bounded, per-player history of authoritative remote snapshots with deterministic interpolation.
 *
 * The buffer is a pure data structure: it uses no socket, thread, wall clock or RNG. The caller
 * feeds authoritative states with [observe] and samples them with [sample] at any render tick.
 *
 * Semantics:
 *
 * - [localPlayerId] is never recorded or sampled, so a local prediction can never be overwritten
 *   by server history;
 * - snapshots must arrive in strictly increasing global tick order; a duplicate or older tick is
 *   ignored and increments [ignoredSnapshotCount];
 * - only players present in the newest observed snapshot remain active. A player that disappears
 *   (leaves) is dropped with its history; a player that appears (joins) starts with a single
 *   snapshot and is clamped to it until a second snapshot arrives;
 * - position and velocity are interpolated linearly, heading uses the shortest wrapped path;
 * - a render tick before the oldest retained snapshot clamps to the oldest, after the newest
 *   clamps to the newest, and a player with only one snapshot clamps to that snapshot;
 * - a missing player is simply absent from the result;
 * - per-player history keeps at most [RemoteInterpolationConfig.maxSnapshots] newest entries.
 */
class RemoteInterpolationBuffer(
    val localPlayerId: String,
    val config: RemoteInterpolationConfig = RemoteInterpolationConfig(),
) {
    init {
        require(NetworkWorld.isValidPlayerId(localPlayerId)) {
            "localPlayerId must match [A-Za-z0-9_.-] (1..64 chars), got '$localPlayerId'"
        }
    }

    private val histories = TreeMap<String, TreeMap<Long, RemoteSnapshot>>()
    private var newestObservedTick: Long = -1L
    private var recorded: Long = 0L
    private var ignored: Long = 0L

    val interpolationDelayTicks: Int get() = config.interpolationDelayTicks

    val maxSnapshots: Int get() = config.maxSnapshots

    /** Newest observed authoritative tick, or `null` before the first snapshot. */
    val latestTick: Long? get() = if (newestObservedTick < 0L) null else newestObservedTick

    /** Number of remote players with retained history. */
    val playerCount: Int get() = histories.size

    /** Total retained snapshots across every remote player. */
    val bufferedSnapshotCount: Int
        get() = histories.values.sumOf { history -> history.size }

    /** Snapshots recorded since construction (duplicates and older ticks excluded). */
    val recordedSnapshotCount: Long get() = recorded

    /** Duplicate, older or stale snapshots rejected since construction. */
    val ignoredSnapshotCount: Long get() = ignored

    /** Active remote player ids, sorted. */
    val playerIds: List<String> get() = histories.keys.toList()

    /**
     * Default render tick for the newest observed snapshot: `latestTick - interpolationDelayTicks`,
     * clamped at `0`. Returns `null` before the first observation.
     */
    fun sampleTick(): Double? {
        val latest = latestTick ?: return null
        return (latest.toDouble() - config.interpolationDelayTicks.toDouble()).coerceAtLeast(0.0)
    }

    /**
     * Records one authoritative world snapshot.
     *
     * [players] is the complete authoritative player list; [localPlayerId] entries are skipped.
     * A tick that is not newer than the last observed tick is ignored as a whole so an out-of-order
     * snapshot cannot roll back the active roster or history. Returns the number of remote
     * snapshots recorded.
     */
    fun observe(tick: Long, players: List<PlayerWorldState>): Int {
        require(tick >= 0L) { "tick must be non-negative, got $tick" }
        if (tick <= newestObservedTick) {
            ignored += 1L
            return 0
        }

        val seen = HashSet<String>(players.size)
        var recordedNow = 0
        // Sorting makes the operation independent of input list order.
        for (player in players.sortedBy { it.playerId }) {
            if (player.playerId == localPlayerId) continue
            seen += player.playerId
            val history = histories.getOrPut(player.playerId) { TreeMap() }
            val newest = history.lastEntry()?.key
            if (newest != null && tick <= newest) {
                ignored += 1L
                continue
            }
            history[tick] = RemoteSnapshot(
                playerId = player.playerId,
                tick = tick,
                x = player.x,
                y = player.y,
                vx = player.vx,
                vy = player.vy,
                heading = player.heading,
            )
            while (history.size > config.maxSnapshots) {
                history.remove(history.firstKey())
            }
            recordedNow += 1
        }

        // Players absent from the newest authoritative state have left.
        val iterator = histories.keys.iterator()
        while (iterator.hasNext()) {
            if (iterator.next() !in seen) iterator.remove()
        }

        newestObservedTick = tick
        recorded += recordedNow.toLong()
        return recordedNow
    }

    /** Drops every retained player and history entry. */
    fun clear() {
        histories.clear()
        newestObservedTick = -1L
    }

    /** Interpolated remote players at [renderTick], sorted by player id. */
    fun sample(renderTick: Double): List<InterpolatedRemotePlayer> {
        require(renderTick.isFinite()) { "renderTick must be finite, got $renderTick" }
        val result = ArrayList<InterpolatedRemotePlayer>(histories.size)
        for ((playerId, history) in histories) {
            result += sampleHistory(playerId, history, renderTick)
        }
        return result
    }

    /** Convenience overload for an integer render tick. */
    fun sample(renderTick: Long): List<InterpolatedRemotePlayer> = sample(renderTick.toDouble())

    /** Interpolated state for one active player, or `null` when the player is unknown. */
    fun samplePlayer(playerId: String, renderTick: Double): InterpolatedRemotePlayer? {
        require(renderTick.isFinite()) { "renderTick must be finite, got $renderTick" }
        val history = histories[playerId] ?: return null
        return sampleHistory(playerId, history, renderTick)
    }

    private fun sampleHistory(
        playerId: String,
        history: TreeMap<Long, RemoteSnapshot>,
        renderTick: Double,
    ): InterpolatedRemotePlayer {
        val oldest = history.firstEntry()
        val newest = history.lastEntry()
        if (renderTick <= oldest.key.toDouble()) {
            return clamped(playerId, renderTick, oldest.value)
        }
        if (renderTick >= newest.key.toDouble()) {
            return clamped(playerId, renderTick, newest.value)
        }
        val lower = history.floorEntry(floor(renderTick).toLong())
            ?: return clamped(playerId, renderTick, oldest.value)
        val upper = history.ceilingEntry(ceil(renderTick).toLong())
            ?: return clamped(playerId, renderTick, newest.value)
        if (lower.key == upper.key) {
            return interpolated(
                playerId = playerId,
                renderTick = renderTick,
                from = lower.value,
                to = upper.value,
                alpha = 0.0,
                clamped = false,
            )
        }
        val span = (upper.key - lower.key).toDouble()
        val alpha = ((renderTick - lower.key.toDouble()) / span).coerceIn(0.0, 1.0)
        return interpolated(
            playerId = playerId,
            renderTick = renderTick,
            from = lower.value,
            to = upper.value,
            alpha = alpha,
            clamped = false,
        )
    }

    private fun interpolated(
        playerId: String,
        renderTick: Double,
        from: RemoteSnapshot,
        to: RemoteSnapshot,
        alpha: Double,
        clamped: Boolean,
    ): InterpolatedRemotePlayer {
        val headingDelta = NetworkWorld.normalizeAngle(to.heading - from.heading)
        return InterpolatedRemotePlayer(
            playerId = playerId,
            renderTick = renderTick,
            fromTick = from.tick,
            toTick = to.tick,
            alpha = alpha,
            clamped = clamped,
            x = lerp(from.x, to.x, alpha),
            y = lerp(from.y, to.y, alpha),
            vx = lerp(from.vx, to.vx, alpha),
            vy = lerp(from.vy, to.vy, alpha),
            heading = NetworkWorld.normalizeAngle(from.heading + headingDelta * alpha),
        )
    }

    private fun clamped(
        playerId: String,
        renderTick: Double,
        snapshot: RemoteSnapshot,
    ): InterpolatedRemotePlayer = InterpolatedRemotePlayer(
        playerId = playerId,
        renderTick = renderTick,
        fromTick = snapshot.tick,
        toTick = snapshot.tick,
        alpha = 0.0,
        clamped = true,
        x = snapshot.x,
        y = snapshot.y,
        vx = snapshot.vx,
        vy = snapshot.vy,
        heading = NetworkWorld.normalizeAngle(snapshot.heading),
    )

    private fun lerp(from: Double, to: Double, alpha: Double): Double =
        from + (to - from) * alpha
}
