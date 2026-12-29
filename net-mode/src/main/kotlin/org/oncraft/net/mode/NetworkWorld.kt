package org.oncraft.net.mode

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.net.NetChecksum
import org.oncraft.net.NetCommand
import java.util.Locale
import java.util.TreeMap
import kotlin.math.PI

/** Read-only state of one world player at a snapshot tick. */
data class PlayerSnapshot(
    val playerId: String,
    val x: Double,
    val y: Double,
    val vx: Double,
    val vy: Double,
    val heading: Double,
)

/**
 * Canonical world snapshot.
 *
 * [checksum] hashes the tick and player list only. [stateChecksum] is [NetChecksum.of] over the
 * complete [state] string and is the value carried by the protocol `Snapshot` payload; it lets
 * [org.oncraft.net.NetSession] reject corrupted JSON independently of the world hash.
 */
data class WorldSnapshot(
    val tick: Long,
    val players: List<PlayerSnapshot>,
    val checksum: String,
    val state: String,
) {
    val stateChecksum: String get() = NetChecksum.of(state)
}

/**
 * Generic, deterministic, host-only 2D world.
 *
 * It knows nothing about ships, races, rendering or sockets. Commands are the game-agnostic
 * `thrust`, `turn` and `brake` operations with a numeric `amount` string. Each [step] advances
 * exactly one fixed step; the caller owns the wall-clock rate. No clock, RNG or thread is used.
 *
 * Players are stored in a [TreeMap], so snapshots and per-tick iteration are always ordered by
 * `playerId`, regardless of join order or network arrival order.
 */
class NetworkWorld(
    val maxPlayers: Int = DEFAULT_MAX_PLAYERS,
    private val stepSeconds: Double = DEFAULT_STEP_SECONDS,
) {
    private val players = TreeMap<String, MutablePlayer>()
    private var currentTick = 0L

    init {
        require(maxPlayers in 1..DEFAULT_MAX_PLAYERS) {
            "maxPlayers must be in 1..$DEFAULT_MAX_PLAYERS, got $maxPlayers"
        }
        require(stepSeconds > 0.0 && stepSeconds.isFinite()) {
            "stepSeconds must be finite and > 0, got $stepSeconds"
        }
    }

    /** Current simulation tick. Starts at `0` and advances only in [step]. */
    val tick: Long get() = currentTick

    val playerCount: Int get() = players.size

    /** Stable sorted player ids currently present in the authoritative world. */
    fun playerIds(): List<String> = players.keys.toList()

    val playerIds: List<String> get() = players.keys.toList()

    /** Adds a player, keeping any existing state when the id is already known (reconnect). */
    fun addPlayer(playerId: String): Result<Boolean> {
        validatePlayerId(playerId)?.let { return Result.Failure(it) }
        if (players.containsKey(playerId)) return Result.Success(false)
        if (players.size >= maxPlayers) {
            return Result.Failure(
                OnCraftError.ValidationError(
                    "World is full: $maxPlayers players, cannot add '$playerId'",
                ),
            )
        }
        players[playerId] = MutablePlayer(playerId)
        return Result.Success(true)
    }

    fun hasPlayer(playerId: String): Boolean = players.containsKey(playerId)

    /** Clears pending movement controls for all players without changing state/tick. */
    fun clearPendingControls() {
        for (player in players.values) {
            player.thrust = 0.0
            player.turn = 0.0
            player.brake = 0.0
        }
    }

    /**
     * Removes a player and its state. Returns `true` when the player existed.
     *
     * The host uses this to expire players that stayed disconnected past the reconnect grace
     * window. A later [addPlayer] with the same id starts from the origin again.
     */
    fun removePlayer(playerId: String): Boolean {
        validatePlayerId(playerId)?.let { return false }
        return players.remove(playerId) != null
    }

    /**
     * Atomically transfers one player's complete simulation state to [target].
     *
     * The transfer moves authority-owned mutable state (position, velocity, heading and pending
     * controls) without copying unrelated players and without changing either world's tick clock.
     * Validation happens before mutation: absent source, same-world transfer, duplicate target id
     * and target capacity failure leave both worlds unchanged. On success the player no longer
     * exists in this world and exists in [target] with identical state.
     */
    fun transferPlayerTo(target: NetworkWorld, playerId: String): Result<PlayerWorldState> {
        if (this === target) {
            return Result.Failure(
                OnCraftError.ValidationError(
                    "Cannot transfer player '$playerId' into the same world",
                ),
            )
        }
        validatePlayerId(playerId)?.let { return Result.Failure(it) }
        val source = players[playerId]
            ?: return Result.Failure(
                OnCraftError.ValidationError("Unknown world player '$playerId'"),
            )
        if (target.players.containsKey(playerId)) {
            return Result.Failure(
                OnCraftError.ValidationError(
                    "Player '$playerId' already exists in target world",
                ),
            )
        }
        if (target.players.size >= target.maxPlayers) {
            return Result.Failure(
                OnCraftError.ValidationError(
                    "Target world is full: ${target.maxPlayers} players, cannot transfer '$playerId'",
                ),
            )
        }
        val transferred = PlayerWorldState(
            playerId = source.playerId,
            x = source.x,
            y = source.y,
            vx = source.vx,
            vy = source.vy,
            heading = source.heading,
            thrust = source.thrust,
            turn = source.turn,
            brake = source.brake,
        )
        target.players[playerId] = MutablePlayer(source.playerId).apply {
            x = source.x
            y = source.y
            vx = source.vx
            vy = source.vy
            heading = source.heading
            thrust = source.thrust
            turn = source.turn
            brake = source.brake
        }
        players.remove(playerId)
        return Result.Success(transferred)
    }

    /**
     * Validates an input frame without mutating the world.
     *
     * [applyCommands] validates as it goes; callers such as predictive clients use this method
     * first so an invalid frame cannot leave a partially applied control behind.
     */
    fun validateCommands(commands: List<NetCommand>): Result<Unit> {
        for (command in commands) {
            if (command.type !in WORLD_COMMANDS) {
                return Result.Failure(
                    OnCraftError.ValidationError(
                        "Unsupported world command '${command.type}'",
                    ),
                )
            }
            try {
                commandAmount(command)
            } catch (error: IllegalArgumentException) {
                return Result.Failure(
                    OnCraftError.ValidationError(
                        error.message ?: "Invalid command '${command.type}'",
                        error,
                    ),
                )
            }
        }
        return Result.Success(Unit)
    }

    /** Applies one input frame's commands to the next [step]. */
    fun applyCommands(playerId: String, commands: List<NetCommand>): Result<Unit> {
        val player = players[playerId]
            ?: return Result.Failure(
                OnCraftError.ValidationError("Unknown world player '$playerId'"),
            )
        // Stage controls so an invalid frame cannot partially mutate authoritative state.
        var nextThrust = player.thrust
        var nextTurn = player.turn
        var nextBrake = player.brake
        for (command in commands) {
            val amount = try {
                commandAmount(command)
            } catch (error: IllegalArgumentException) {
                return Result.Failure(
                    OnCraftError.ValidationError(
                        error.message ?: "Invalid command '${command.type}'",
                        error,
                    ),
                )
            }
            when (command.type) {
                "thrust" -> nextThrust = amount
                "turn" -> nextTurn = amount
                "brake" -> nextBrake = amount
                else -> {
                    return Result.Failure(
                        OnCraftError.ValidationError(
                            "Unsupported world command '${command.type}' for '$playerId'",
                        ),
                    )
                }
            }
        }
        player.thrust = nextThrust
        player.turn = nextTurn
        player.brake = nextBrake
        return Result.Success(Unit)
    }

    /**
     * Advances the world by exactly one fixed step.
     *
     * Integration order is fixed and every player is processed by ascending `playerId`. Controls
     * are consumed and reset for the next step.
     */
    fun step(): Result<Long> {
        if (currentTick == Long.MAX_VALUE) {
            return Result.Failure(
                OnCraftError.EngineError("World tick counter overflow at ${Long.MAX_VALUE}"),
            )
        }
        val dt = stepSeconds
        for (player in players.values) {
            val thrust = player.thrust
            val turn = player.turn
            val brake = player.brake

            val accelerationX = StrictMath.cos(player.heading) * thrust * THRUST_ACCELERATION
            val accelerationY = StrictMath.sin(player.heading) * thrust * THRUST_ACCELERATION

            var vx = (player.vx + accelerationX * dt) * DRAG_PER_STEP
            var vy = (player.vy + accelerationY * dt) * DRAG_PER_STEP
            val brakeFactor = 1.0 - brake * BRAKE_PER_STEP
            vx *= brakeFactor
            vy *= brakeFactor

            player.heading = normalizeAngle(player.heading + turn * TURN_RATE * dt)
            player.x += vx * dt
            player.y += vy * dt
            player.vx = vx
            player.vy = vy

            player.thrust = 0.0
            player.turn = 0.0
            player.brake = 0.0
        }
        currentTick += 1
        return Result.Success(currentTick)
    }

    /** Builds the canonical snapshot for the current tick. */
    fun snapshot(): WorldSnapshot = snapshotFor(players.keys)

    /** Builds a canonical snapshot containing only [playerIds] (sorted by id). */
    fun snapshotFor(playerIds: Collection<String>): WorldSnapshot {
        val allowed = playerIds.toSet()
        val rows = players.values
            .asSequence()
            .filter { it.playerId in allowed }
            .map { player ->
                PlayerSnapshot(
                    playerId = player.playerId,
                    x = player.x,
                    y = player.y,
                    vx = player.vx,
                    vy = player.vy,
                    heading = player.heading,
                )
            }
            .toList()
        return snapshotOf(currentTick, rows)
    }

    /**
     * Exports the exact world state, including pending controls and full-precision doubles.
     *
     * The result can be passed to [restore] to continue the identical trajectory. Players are
     * ordered by `playerId`, matching [snapshot] order.
     */
    fun snapshotState(): NetworkWorldState = NetworkWorldState(
        tick = currentTick,
        players = players.values.map { player ->
            PlayerWorldState(
                playerId = player.playerId,
                x = player.x,
                y = player.y,
                vx = player.vx,
                vy = player.vy,
                heading = player.heading,
                thrust = player.thrust,
                turn = player.turn,
                brake = player.brake,
            )
        },
    )

    /**
     * Replaces the whole world with [state].
     *
     * This is an exact restore: the tick, player set, positions, velocities, headings and pending
     * controls all come from the state. Existing players not present in the state are removed.
     * Malformed states, duplicate or unsorted players, a player count above [maxPlayers] and
     * non-finite values fail without mutating the world.
     */
    fun restore(state: NetworkWorldState): Result<Unit> {
        when (val validated = state.validate()) {
            is Result.Failure -> return validated
            is Result.Success -> Unit
        }
        if (state.players.size > maxPlayers) {
            return Result.Failure(
                OnCraftError.ValidationError(
                    "World state has ${state.players.size} players, maximum is $maxPlayers",
                ),
            )
        }
        players.clear()
        for (source in state.players) {
            players[source.playerId] = MutablePlayer(source.playerId).apply {
                x = source.x
                y = source.y
                vx = source.vx
                vy = source.vy
                heading = source.heading
                thrust = source.thrust
                turn = source.turn
                brake = source.brake
            }
        }
        currentTick = state.tick
        return Result.Success(Unit)
    }

    private fun commandAmount(command: NetCommand): Double {
        val text = command.payload["amount"] ?: "1"
        val value = text.toDoubleOrNull()
            ?: throw IllegalArgumentException(
                "Command '${command.type}' amount must be a number, got '$text'",
            )
        if (!value.isFinite()) {
            throw IllegalArgumentException(
                "Command '${command.type}' amount must be finite, got '$text'",
            )
        }
        return when (command.type) {
            "thrust" -> value.coerceIn(-1.0, 1.0)
            "turn" -> value.coerceIn(-1.0, 1.0)
            "brake" -> value.coerceIn(0.0, 1.0)
            else -> value
        }
    }

    private fun validatePlayerId(playerId: String): OnCraftError? {
        if (!PLAYER_ID.matches(playerId)) {
            return OnCraftError.ValidationError(
                "Player id must match ${PLAYER_ID.pattern} (1..64 chars), got '$playerId'",
            )
        }
        return null
    }

    companion object {
        const val DEFAULT_MAX_PLAYERS: Int = 8
        const val DEFAULT_STEP_SECONDS: Double = 1.0 / 60.0

        private const val THRUST_ACCELERATION = 24.0
        private const val TURN_RATE = 2.0
        private const val DRAG_PER_STEP = 0.995
        private const val BRAKE_PER_STEP = 0.08
        internal val PLAYER_ID = Regex("[A-Za-z0-9_.-]{1,64}")
        private val TWO_PI = 2.0 * PI
        private val WORLD_COMMANDS = setOf("thrust", "turn", "brake")

        /** True when [playerId] satisfies the world player-id contract. */
        fun isValidPlayerId(playerId: String): Boolean = PLAYER_ID.matches(playerId)

        /**
         * Canonical JSON number formatting: six decimals, no locale, no negative zero.
         * [StrictMath.rint] keeps rounding platform-independent.
         */
        internal fun format(value: Double): String {
            val rounded = StrictMath.rint(value * 1_000_000.0) / 1_000_000.0
            val safe = if (rounded == 0.0 || rounded == -0.0) 0.0 else rounded
            return String.format(Locale.ROOT, "%.6f", safe)
        }

        /** Builds the canonical snapshot payload shared by [snapshot] and state export. */
        internal fun snapshotOf(tick: Long, rows: List<PlayerSnapshot>): WorldSnapshot {
            val body = buildString {
                append("{\"tick\":").append(tick).append(",\"players\":[")
                rows.forEachIndexed { index, row ->
                    if (index > 0) append(',')
                    append("{\"id\":\"").append(row.playerId).append("\"")
                    append(",\"x\":").append(format(row.x))
                    append(",\"y\":").append(format(row.y))
                    append(",\"vx\":").append(format(row.vx))
                    append(",\"vy\":").append(format(row.vy))
                    append(",\"heading\":").append(format(row.heading))
                    append('}')
                }
                append("]}")
            }
            val checksum = NetChecksum.of(body)
            val state = body.dropLast(1) + ",\"checksum\":\"" + checksum + "\"}"
            return WorldSnapshot(
                tick = tick,
                players = rows,
                checksum = checksum,
                state = state,
            )
        }

        /** Normalizes an angle to `[-PI, PI)`. */
        fun normalizeAngle(angle: Double): Double {
            var value = angle % TWO_PI
            if (value >= PI) value -= TWO_PI
            if (value < -PI) value += TWO_PI
            return value
        }
    }

    private class MutablePlayer(val playerId: String) {
        var x: Double = 0.0
        var y: Double = 0.0
        var vx: Double = 0.0
        var vy: Double = 0.0
        var heading: Double = 0.0
        var thrust: Double = 0.0
        var turn: Double = 0.0
        var brake: Double = 0.0
    }
}
