package org.oncraft.net.prediction

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.net.NetCommand
import org.oncraft.net.mode.NetworkWorld
import org.oncraft.net.mode.NetworkWorldState
import org.oncraft.net.mode.PlayerWorldState
import org.oncraft.net.mode.WorldSnapshot
import java.util.TreeMap

/** Visual local pose including the optional decaying reconciliation offset. */
data class PredictedPose(
    val x: Double,
    val y: Double,
    val heading: Double,
)

/**
 * Deterministic client-side prediction and reconciliation for the generic host-authoritative
 * [NetworkWorld].
 *
 * The engine owns a prediction world that contains only [localPlayerId]. Local input is applied
 * immediately, one fixed step per [applyLocalInput] call, and the state plus commands are recorded
 * per tick. Remote players never enter the prediction world: they are copied from the latest
 * authoritative snapshot and stay frozen until the next snapshot, which keeps them out of local
 * prediction and replay. When [remoteInterpolation] is configured, reconciled snapshots are also
 * fed to a bounded [RemoteInterpolationBuffer], so [renderState] can display remote players
 * interpolated at any render tick while [predictedState] and [reconcile] stay unchanged.
 *
 * [reconcile] applies a server snapshot at its tick, replays every retained unacknowledged local
 * input up to the current predicted tick and reports the error between the previously predicted
 * local state at the server tick and the authoritative one. It uses no socket, thread, wall clock
 * or RNG; the caller drives both input and snapshot timing.
 *
 * The caller must use the same `stepSeconds` as the host. The wire snapshot does not carry the
 * simulation step, so a mismatch cannot be detected from a snapshot alone.
 */
class PredictionEngine(
    val localPlayerId: String,
    val config: PredictionConfig = PredictionConfig(),
    stepSeconds: Double = NetworkWorld.DEFAULT_STEP_SECONDS,
    remoteInterpolation: RemoteInterpolationConfig? = null,
) {
    init {
        require(NetworkWorld.isValidPlayerId(localPlayerId)) {
            "localPlayerId must match [A-Za-z0-9_.-] (1..64 chars), got '$localPlayerId'"
        }
        require(stepSeconds > 0.0 && stepSeconds.isFinite()) {
            "stepSeconds must be finite and > 0, got $stepSeconds"
        }
    }

    /**
     * Optional bounded history of authoritative remote snapshots. When present, [renderState] can
     * sample remote players at any render tick; the local player is never recorded in it.
     */
    val interpolation: RemoteInterpolationBuffer? =
        remoteInterpolation?.let { RemoteInterpolationBuffer(localPlayerId, it) }

    private val predictionWorld = NetworkWorld(maxPlayers = 1, stepSeconds = stepSeconds)
    private val remotePlayers = TreeMap<String, PlayerWorldState>()
    private val history = PredictionHistory(config.historyTicks)

    private var lastAppliedServerTick: Long? = null
    private var localPlayerPresent: Boolean = false
    private var lastOutcome: ReconcileOutcome = ReconcileOutcome.NONE
    private var corrections: Long = 0L
    private var replayCount: Int = 0
    private var totalReplayCount: Long = 0L
    private var positionError: Double = 0.0
    private var headingError: Double = 0.0
    private var errorAvailable: Boolean = false

    private var visualOffsetX: Double = 0.0
    private var visualOffsetY: Double = 0.0
    private var visualOffsetHeading: Double = 0.0

    /** Current predicted tick. Before the first snapshot it is the constructor tick `0`. */
    val predictedTick: Long get() = predictionWorld.tick

    /** Last applied server tick, or `-1` before the first snapshot. */
    val lastServerTick: Long get() = lastAppliedServerTick ?: -1L

    /** True once at least one snapshot initialized the engine. */
    val isInitialized: Boolean get() = lastAppliedServerTick != null

    /** True when the latest applied snapshot contained [localPlayerId]. */
    val hasLocalPlayer: Boolean get() = localPlayerPresent

    val historySize: Int get() = history.size

    /** Predicted local state, or `null` when the local player is not in the authoritative world. */
    fun localPlayerState(): PlayerWorldState? =
        predictionWorld.snapshotState().players.firstOrNull()

    /**
     * Combined predicted world state: local player at [predictedTick], remote players frozen at
     * their latest authoritative snapshot values. Players are sorted by id.
     */
    fun predictedState(): NetworkWorldState {
        val combined = ArrayList<PlayerWorldState>(remotePlayers.size + 1)
        combined.addAll(remotePlayers.values)
        localPlayerState()?.let { combined.add(it) }
        combined.sortBy { it.playerId }
        return NetworkWorldState(predictionWorld.tick, combined)
    }

    /** Canonical display snapshot of [predictedState], ready for snapshot-oriented consumers. */
    fun predictedSnapshot(): Result<WorldSnapshot> = predictedState().toSnapshot()

    /**
     * Merged render view with the predicted local player and remote players sampled at
     * [renderTick].
     *
     * - The local player always comes from the prediction world at [predictedTick]; authoritative
     *   local history is never used for display.
     * - With an [interpolation] buffer, remote players are interpolated at [renderTick]. When
     *   [renderTick] is `null`, [RemoteInterpolationBuffer.sampleTick] is used
     *   (`latestRemoteTick - interpolationDelayTicks`).
     * - Without interpolation the result is exactly [predictedState], so existing callers keep
     *   their frozen-at-snapshot behaviour.
     *
     * [PredictionRenderState.sampledRemoteTick] is the tick remote players were sampled at; the
     * returned predicted tick is always the local simulation tick.
     */
    fun renderState(renderTick: Double? = null): PredictionRenderState {
        val buffer = interpolation
        if (buffer == null) {
            val state = predictedState()
            return PredictionRenderState(
                predictedTick = state.tick,
                sampledRemoteTick = lastAppliedServerTick?.toDouble() ?: -1.0,
                interpolated = false,
                localPlayerId = localPlayerId,
                players = state.players,
            )
        }
        val sampled = renderTick ?: buffer.sampleTick() ?: (lastAppliedServerTick?.toDouble() ?: 0.0)
        val remotes = buffer.sample(sampled).map { it.toPlayerWorldState() }
        val local = localPlayerState()
        val combined = ArrayList<PlayerWorldState>(remotes.size + 1)
        combined.addAll(remotes)
        local?.let { combined.add(it) }
        combined.sortBy { it.playerId }
        return PredictionRenderState(
            predictedTick = predictionWorld.tick,
            sampledRemoteTick = sampled,
            interpolated = true,
            localPlayerId = localPlayerId,
            players = combined,
        )
    }

    /** Canonical display snapshot of [renderState], ready for [WorldSnapshot] consumers. */
    fun renderSnapshot(renderTick: Double? = null): Result<WorldSnapshot> {
        val state = renderState(renderTick)
        return NetworkWorldState(state.predictedTick, state.players).toSnapshot()
    }

    /**
     * Applies one local input frame at the current predicted tick and advances exactly one fixed
     * step. Commands are validated before mutation, so an invalid frame leaves the world and the
     * history untouched.
     */
    fun applyLocalInput(commands: List<NetCommand>): Result<PredictedInput> {
        if (!localPlayerPresent) {
            return failure(
                "Local player '$localPlayerId' is not present in the latest authoritative snapshot",
            )
        }
        if (predictionWorld.tick == Long.MAX_VALUE) {
            return failure("Predicted tick counter overflow at ${Long.MAX_VALUE}")
        }
        when (val validated = predictionWorld.validateCommands(commands)) {
            is Result.Failure -> return validated
            is Result.Success -> Unit
        }

        val canonical = commands.map { command ->
            NetCommand(command.type, command.payload.toSortedMap())
        }
        val tick = predictionWorld.tick
        val stateAtTick = localPlayerState()
            ?: return failure("Prediction world lost local player '$localPlayerId'")

        when (val applied = predictionWorld.applyCommands(localPlayerId, canonical)) {
            is Result.Failure -> return applied
            is Result.Success -> Unit
        }
        when (val stepped = predictionWorld.step()) {
            is Result.Failure -> return stepped
            is Result.Success -> Unit
        }
        val input = PredictedInput(tick, canonical)
        when (val recorded = history.record(input, stateAtTick)) {
            is Result.Failure -> return recorded
            is Result.Success -> Unit
        }
        decayVisualSmoothing()
        return Result.Success(input)
    }

    /**
     * Applies an authoritative snapshot and reconciles the local prediction.
     *
     * Handling is deterministic:
     * - the first valid snapshot initializes the world and is never replayed;
     * - a snapshot with the last applied tick is ignored and leaves every stat unchanged;
     * - an older snapshot is ignored;
     * - a snapshot ahead of the predicted tick resynchronises without replay;
     * - a missing local player applies remote players and suspends local prediction until the next
     *   snapshot contains the local player;
     * - otherwise the authoritative local state is installed and retained unacknowledged inputs
     *   in `[serverTick, predictedTick)` are replayed, bounded by [PredictionConfig.maxReplayTicks];
     * - if replay history is incomplete the client resynchronises and reports
     *   [ReconcileOutcome.RESYNC_HISTORY].
     *
     * Reconcile never throws for an invalid snapshot; it returns a validation failure and leaves
     * the previous prediction intact.
     */
    fun reconcile(snapshot: WorldSnapshot): Result<ReconcileResult> {
        val state = when (val parsed = NetworkWorldState.fromSnapshot(snapshot)) {
            is Result.Failure -> return parsed
            is Result.Success -> parsed.value
        }
        val serverTick = state.tick
        val appliedTick = lastAppliedServerTick
        if (appliedTick != null) {
            if (serverTick == appliedTick) {
                return Result.Success(ignored(ReconcileOutcome.IGNORED_DUPLICATE, serverTick))
            }
            if (serverTick < appliedTick) {
                return Result.Success(ignored(ReconcileOutcome.IGNORED_OLD, serverTick))
            }
        }

        // Only strictly newer snapshots reach this point, so the remote history stays monotonic.
        // The buffer excludes the local player and never influences prediction or reconcile. A
        // caller that already fed the buffer (for example a session that observes on arrival) is
        // not recorded twice.
        interpolation?.let { buffer ->
            val latest = buffer.latestTick
            if (latest == null || serverTick > latest) {
                buffer.observe(serverTick, state.players)
            }
        }

        val first = appliedTick == null
        val authoritativeLocal = state.players.firstOrNull { it.playerId == localPlayerId }
        val authoritativeRemotes = state.players.filter { it.playerId != localPlayerId }
        val previousPredictedTick = predictionWorld.tick
        val previousLocalPresent = localPlayerPresent
        val previousPose = if (previousLocalPresent) localPlayerState() else null

        var measuredPosition = 0.0
        var measuredHeading = 0.0
        var measuredAvailable = false
        if (!first && previousLocalPresent && authoritativeLocal != null) {
            val predictedAtServer = predictedLocalStateAt(serverTick)
            if (predictedAtServer != null) {
                measuredPosition = positionError(predictedAtServer, authoritativeLocal)
                measuredHeading = headingError(predictedAtServer, authoritativeLocal)
                measuredAvailable = true
            }
        }

        var outcome: ReconcileOutcome
        var replayed = 0

        if (first) {
            val installed = installAuthoritative(serverTick, authoritativeLocal)
            if (installed is Result.Failure) return installed
            history.clear()
            localPlayerPresent = authoritativeLocal != null
            outcome = ReconcileOutcome.INITIALIZED
        } else if (authoritativeLocal == null) {
            val installed = installAuthoritative(serverTick, null)
            if (installed is Result.Failure) return installed
            history.clear()
            localPlayerPresent = false
            outcome = ReconcileOutcome.MISSING_LOCAL_PLAYER
        } else if (serverTick > previousPredictedTick) {
            val installed = installAuthoritative(serverTick, authoritativeLocal)
            if (installed is Result.Failure) return installed
            history.clear()
            localPlayerPresent = true
            outcome = ReconcileOutcome.RESYNC_AHEAD
        } else {
            val lag = previousPredictedTick - serverTick
            val replayable = previousLocalPresent &&
                lag <= config.maxReplayTicks.toLong() &&
                (lag == 0L || history.hasEntries(serverTick, previousPredictedTick))
            if (!replayable) {
                val installed = installAuthoritative(serverTick, authoritativeLocal)
                if (installed is Result.Failure) return installed
                history.clear()
                localPlayerPresent = true
                outcome = ReconcileOutcome.RESYNC_HISTORY
            } else {
                val installed = installAuthoritative(serverTick, authoritativeLocal)
                if (installed is Result.Failure) return installed
                if (lag > 0L) {
                    when (val replay = replay(serverTick, previousPredictedTick)) {
                        is Result.Failure -> {
                            // History was validated above, so this only guards a corrupted entry.
                            val restored = installAuthoritative(serverTick, authoritativeLocal)
                            if (restored is Result.Failure) return restored
                            history.clear()
                            localPlayerPresent = true
                            outcome = ReconcileOutcome.RESYNC_HISTORY
                        }
                        is Result.Success -> {
                            replayed = replay.value
                            history.discardBefore(serverTick)
                            localPlayerPresent = true
                            outcome = ReconcileOutcome.RECONCILED
                        }
                    }
                } else {
                    history.discardBefore(serverTick)
                    localPlayerPresent = true
                    outcome = ReconcileOutcome.RECONCILED
                }
            }
        }

        remotePlayers.clear()
        authoritativeRemotes.forEach { remotePlayers[it.playerId] = it }

        lastAppliedServerTick = serverTick
        lastOutcome = outcome
        replayCount = replayed
        totalReplayCount += replayed.toLong()
        if (outcome != ReconcileOutcome.INITIALIZED) corrections += 1L
        positionError = if (measuredAvailable) measuredPosition else 0.0
        headingError = if (measuredAvailable) measuredHeading else 0.0
        errorAvailable = measuredAvailable

        updateVisualOffset(previousPose, first, outcome)

        return Result.Success(
            ReconcileResult(
                outcome = outcome,
                serverTick = serverTick,
                predictedTick = predictionWorld.tick,
                replayedTicks = replayed,
                positionError = positionError,
                headingError = headingError,
                errorAvailable = errorAvailable,
            ),
        )
    }

    /**
     * Returns the engine to its fresh, uninitialised state.
     *
     * Used when the transport reconnects to a restarted host whose tick counter starts over: the
     * old prediction history, remote players and statistics describe a different world epoch and
     * must not be reconciled against new snapshots. The next snapshot initialises the world again.
     */
    fun reset() {
        predictionWorld.restore(NetworkWorldState(tick = 0L, players = emptyList())).getOrThrow()
        remotePlayers.clear()
        history.clear()
        interpolation?.clear()
        lastAppliedServerTick = null
        localPlayerPresent = false
        lastOutcome = ReconcileOutcome.NONE
        corrections = 0L
        replayCount = 0
        totalReplayCount = 0L
        positionError = 0.0
        headingError = 0.0
        errorAvailable = false
        clearVisualOffset()
    }

    /** Stable bookkeeping snapshot. */
    fun stats(): PredictionStats = PredictionStats(
        predictedTick = predictionWorld.tick,
        lastServerTick = lastAppliedServerTick ?: -1L,
        replayCount = replayCount,
        totalReplayCount = totalReplayCount,
        positionError = positionError,
        headingError = headingError,
        corrections = corrections,
        historySize = history.size,
        lastOutcome = lastOutcome,
        localPlayerPresent = localPlayerPresent,
        errorAvailable = errorAvailable,
    )

    /**
     * Local pose plus the decaying visual correction offset. `null` when the local player is
     * absent. Use this for rendering; [localPlayerState] stays the simulated truth.
     */
    fun visualPose(): PredictedPose? {
        val local = localPlayerState() ?: return null
        return PredictedPose(
            x = local.x + visualOffsetX,
            y = local.y + visualOffsetY,
            heading = NetworkWorld.normalizeAngle(local.heading + visualOffsetHeading),
        )
    }

    private fun installAuthoritative(tick: Long, local: PlayerWorldState?): Result<Unit> {
        val players = if (local == null) emptyList() else listOf(local)
        return predictionWorld.restore(NetworkWorldState(tick, players))
    }

    private fun replay(fromTick: Long, toTick: Long): Result<Int> {
        var tick = fromTick
        var replayed = 0
        while (tick < toTick) {
            val input = history.inputAt(tick)
                ?: return failure("Missing prediction history for tick $tick")
            val stateAtTick = localPlayerState()
                ?: return failure("Prediction world lost local player '$localPlayerId'")
            history.updateStateAt(tick, stateAtTick)
            when (val applied = predictionWorld.applyCommands(localPlayerId, input.commands)) {
                is Result.Failure -> return Result.Failure(applied.error)
                is Result.Success -> Unit
            }
            when (val stepped = predictionWorld.step()) {
                is Result.Failure -> return Result.Failure(stepped.error)
                is Result.Success -> Unit
            }
            tick += 1L
            replayed += 1
        }
        return Result.Success(replayed)
    }

    private fun predictedLocalStateAt(tick: Long): PlayerWorldState? {
        if (!localPlayerPresent) return null
        return when {
            tick == predictionWorld.tick -> localPlayerState()
            tick < predictionWorld.tick -> history.stateAt(tick)
            else -> null
        }
    }

    private fun updateVisualOffset(
        previousPose: PlayerWorldState?,
        first: Boolean,
        outcome: ReconcileOutcome,
    ) {
        val current = localPlayerState()
        if (
            config.correctionSmoothing <= 0.0 ||
            first ||
            previousPose == null ||
            current == null ||
            outcome == ReconcileOutcome.MISSING_LOCAL_PLAYER
        ) {
            clearVisualOffset()
            return
        }
        visualOffsetX = previousPose.x - current.x
        visualOffsetY = previousPose.y - current.y
        visualOffsetHeading = NetworkWorld.normalizeAngle(previousPose.heading - current.heading)
        normaliseVisualOffset()
    }

    private fun decayVisualSmoothing() {
        if (visualOffsetX == 0.0 && visualOffsetY == 0.0 && visualOffsetHeading == 0.0) return
        if (config.correctionSmoothing <= 0.0) {
            clearVisualOffset()
            return
        }
        val factor = 1.0 - config.correctionSmoothing
        visualOffsetX *= factor
        visualOffsetY *= factor
        visualOffsetHeading = NetworkWorld.normalizeAngle(visualOffsetHeading * factor)
        normaliseVisualOffset()
    }

    private fun normaliseVisualOffset() {
        if (
            StrictMath.abs(visualOffsetX) < VISUAL_EPSILON &&
            StrictMath.abs(visualOffsetY) < VISUAL_EPSILON &&
            StrictMath.abs(visualOffsetHeading) < VISUAL_EPSILON
        ) {
            clearVisualOffset()
        }
    }

    private fun clearVisualOffset() {
        visualOffsetX = 0.0
        visualOffsetY = 0.0
        visualOffsetHeading = 0.0
    }

    private fun ignored(outcome: ReconcileOutcome, serverTick: Long): ReconcileResult =
        ReconcileResult(
            outcome = outcome,
            serverTick = serverTick,
            predictedTick = predictionWorld.tick,
            replayedTicks = 0,
            positionError = 0.0,
            headingError = 0.0,
            errorAvailable = false,
        )

    private fun positionError(predicted: PlayerWorldState, authoritative: PlayerWorldState): Double {
        val dx = predicted.x - authoritative.x
        val dy = predicted.y - authoritative.y
        return StrictMath.sqrt(dx * dx + dy * dy)
    }

    private fun headingError(predicted: PlayerWorldState, authoritative: PlayerWorldState): Double {
        val difference = NetworkWorld.normalizeAngle(predicted.heading - authoritative.heading)
        return StrictMath.abs(difference)
    }

    private fun failure(message: String): Result.Failure =
        Result.Failure(OnCraftError.ValidationError(message))

    companion object {
        private const val VISUAL_EPSILON = 1e-9
    }
}
