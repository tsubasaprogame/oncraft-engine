package org.oncraft.net.mode

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import kotlin.math.PI

/**
 * Mutable state of one world player, including the controls waiting for the next [NetworkWorld.step].
 *
 * [playerId] corresponds to the protocol snapshot field `id`. The control values are the clamped
 * values produced by [NetworkWorld.applyCommands]; they are reset to `0.0` after a step.
 */
data class PlayerWorldState(
    val playerId: String,
    val x: Double,
    val y: Double,
    val vx: Double,
    val vy: Double,
    val heading: Double,
    val thrust: Double = 0.0,
    val turn: Double = 0.0,
    val brake: Double = 0.0,
)

/**
 * Exact, deterministic state of a [NetworkWorld] at one tick.
 *
 * The list is canonical: players are strictly ordered by `playerId` and each id occurs once. Unlike
 * the protocol snapshot state, this representation keeps full-precision doubles and pending
 * controls, so [NetworkWorld.snapshotState] followed by [NetworkWorld.restore] continues the same
 * trajectory bit-for-bit.
 *
 * [parse] reads the protocol snapshot `state` JSON (the shape produced by [NetworkWorld.snapshot]).
 * Controls are optional there because [NetworkWorld] consumes and resets them before it snapshots;
 * an absent control is read as `0.0`.
 */
data class NetworkWorldState(
    val tick: Long,
    val players: List<PlayerWorldState>,
) {
    /** Validates tick, player ids, canonical order, finite numbers and value ranges. */
    fun validate(): Result<Unit> {
        if (tick < 0L) {
            return failure("World tick must be non-negative, got $tick")
        }
        if (players.size > NetworkWorld.DEFAULT_MAX_PLAYERS) {
            return failure(
                "World state has ${players.size} players, maximum is " +
                    "${NetworkWorld.DEFAULT_MAX_PLAYERS}",
            )
        }
        var previousId: String? = null
        val seen = HashSet<String>(players.size)
        players.forEachIndexed { index, player ->
            if (!NetworkWorld.isValidPlayerId(player.playerId)) {
                return failure(
                    "players[$index].id '${player.playerId}' must match " +
                        "${NetworkWorld.PLAYER_ID.pattern} (1..64 chars)",
                )
            }
            if (!seen.add(player.playerId)) {
                return failure("Duplicate player '${player.playerId}' in world state")
            }
            previousId?.let { previous ->
                if (player.playerId <= previous) {
                    return failure(
                        "World state players must be sorted by playerId; " +
                            "'${player.playerId}' follows '$previous'",
                    )
                }
            }
            previousId = player.playerId
            validatedNumber(player.x, "players[$index].x")?.let { return it }
            validatedNumber(player.y, "players[$index].y")?.let { return it }
            validatedNumber(player.vx, "players[$index].vx")?.let { return it }
            validatedNumber(player.vy, "players[$index].vy")?.let { return it }
            validatedNumber(player.heading, "players[$index].heading")?.let { return it }
            if (player.heading < -PI || player.heading >= PI) {
                return failure(
                    "players[$index].heading must be in [-PI, PI), got ${player.heading}",
                )
            }
            validatedRange(player.thrust, -1.0, 1.0, "players[$index].thrust")?.let { return it }
            validatedRange(player.turn, -1.0, 1.0, "players[$index].turn")?.let { return it }
            validatedRange(player.brake, 0.0, 1.0, "players[$index].brake")?.let { return it }
        }
        return Result.Success(Unit)
    }

    /**
     * Builds the canonical protocol snapshot for this state.
     *
     * Pending controls are not part of the wire format. Numbers use the same six-decimal
     * canonical formatting as [NetworkWorld.snapshot], so the result is byte-identical to a
     * snapshot of a world restored from the same values.
     */
    fun toSnapshot(): Result<WorldSnapshot> {
        when (val validated = validate()) {
            is Result.Failure -> return validated
            is Result.Success -> Unit
        }
        val rows = players.map { player ->
            PlayerSnapshot(
                playerId = player.playerId,
                x = player.x,
                y = player.y,
                vx = player.vx,
                vy = player.vy,
                heading = player.heading,
            )
        }
        return Result.Success(NetworkWorld.snapshotOf(tick, rows))
    }

    companion object {
        private val mapper = ObjectMapper()

        /**
         * Parses the canonical snapshot `state` JSON produced by [NetworkWorld.snapshot].
         *
         * Unknown fields are ignored so the checksum field stays harmless. Missing required
         * fields, duplicate player ids, non-numeric or non-finite values, invalid ids and invalid
         * ticks fail with a validation error and never throw.
         */
        fun parse(json: String): Result<NetworkWorldState> {
            if (json.isBlank()) {
                return failure("World state JSON must not be blank")
            }
            val root = try {
                mapper.readTree(json)
            } catch (error: Exception) {
                return failure("World state JSON is invalid: ${error.message}", error)
            }
            if (root !is ObjectNode) {
                return failure("World state JSON root must be an object")
            }
            val tick = requiredTick(root)
            if (tick is Result.Failure) return tick
            val players = requiredPlayers(root)
            if (players is Result.Failure) return players
            val state = NetworkWorldState(
                tick = (tick as Result.Success).value,
                players = (players as Result.Success).value,
            )
            return when (val validated = state.validate()) {
                is Result.Failure -> validated
                is Result.Success -> Result.Success(state)
            }
        }

        /**
         * Reads a [WorldSnapshot] state and verifies that its tick and player ids agree with the
         * snapshot header. Numeric values are compared only through the canonical six-decimal
         * wire representation, so no exact-double equality is required.
         */
        fun fromSnapshot(snapshot: WorldSnapshot): Result<NetworkWorldState> {
            if (snapshot.tick < 0L) {
                return failure("Snapshot tick must be non-negative, got ${snapshot.tick}")
            }
            val parsed = when (val state = parse(snapshot.state)) {
                is Result.Failure -> return state
                is Result.Success -> state.value
            }
            if (parsed.tick != snapshot.tick) {
                return failure(
                    "Snapshot tick ${snapshot.tick} does not match state tick ${parsed.tick}",
                )
            }
            val parsedIds = parsed.players.map { it.playerId }
            val headerIds = snapshot.players.map { it.playerId }
            if (parsedIds != headerIds) {
                return failure(
                    "Snapshot player ids $headerIds do not match state player ids $parsedIds",
                )
            }
            return Result.Success(parsed)
        }

        private fun requiredTick(root: ObjectNode): Result<Long> {
            val node = root.get("tick")
                ?: return failure("World state is missing required field 'tick'")
            if (!node.isIntegralNumber || !node.canConvertToLong()) {
                return failure("World state field 'tick' must be a 64-bit integer")
            }
            val value = node.longValue()
            if (value < 0L) {
                return failure("World state field 'tick' must be non-negative, got $value")
            }
            return Result.Success(value)
        }

        private fun requiredPlayers(root: ObjectNode): Result<List<PlayerWorldState>> {
            val node = root.get("players")
                ?: return failure("World state is missing required field 'players'")
            if (node !is ArrayNode) {
                return failure("World state field 'players' must be an array")
            }
            val players = ArrayList<PlayerWorldState>(node.size())
            node.forEachIndexed { index, playerNode ->
                val parsed = parsePlayer(playerNode, index)
                if (parsed is Result.Failure) return parsed
                players += (parsed as Result.Success).value
            }
            return Result.Success(players)
        }

        private fun parsePlayer(node: JsonNode, index: Int): Result<PlayerWorldState> {
            if (node !is ObjectNode) {
                return failure("World state players[$index] must be an object")
            }
            val idNode = node.get("id")
                ?: return failure("World state players[$index] is missing required field 'id'")
            if (!idNode.isTextual) {
                return failure("World state players[$index].id must be a string")
            }
            val playerId = idNode.textValue()
            if (!NetworkWorld.isValidPlayerId(playerId)) {
                return failure(
                    "World state players[$index].id '$playerId' must match " +
                        "${NetworkWorld.PLAYER_ID.pattern} (1..64 chars)",
                )
            }
            val x = requiredNumber(node, "x", index)
            if (x is Result.Failure) return x
            val y = requiredNumber(node, "y", index)
            if (y is Result.Failure) return y
            val vx = requiredNumber(node, "vx", index)
            if (vx is Result.Failure) return vx
            val vy = requiredNumber(node, "vy", index)
            if (vy is Result.Failure) return vy
            val heading = requiredNumber(node, "heading", index)
            if (heading is Result.Failure) return heading
            val thrust = optionalNumber(node, "thrust", index)
            if (thrust is Result.Failure) return thrust
            val turn = optionalNumber(node, "turn", index)
            if (turn is Result.Failure) return turn
            val brake = optionalNumber(node, "brake", index)
            if (brake is Result.Failure) return brake
            return Result.Success(
                PlayerWorldState(
                    playerId = playerId,
                    x = (x as Result.Success).value,
                    y = (y as Result.Success).value,
                    vx = (vx as Result.Success).value,
                    vy = (vy as Result.Success).value,
                    heading = (heading as Result.Success).value,
                    thrust = (thrust as Result.Success).value,
                    turn = (turn as Result.Success).value,
                    brake = (brake as Result.Success).value,
                ),
            )
        }

        private fun requiredNumber(
            node: ObjectNode,
            field: String,
            index: Int,
        ): Result<Double> {
            val value = node.get(field)
                ?: return failure(
                    "World state players[$index] is missing required field '$field'",
                )
            return number(value, "players[$index].$field")
        }

        private fun optionalNumber(
            node: ObjectNode,
            field: String,
            index: Int,
        ): Result<Double> {
            val value = node.get(field)
            if (value == null || value.isNull) return Result.Success(0.0)
            return number(value, "players[$index].$field")
        }

        private fun number(node: JsonNode, field: String): Result<Double> {
            if (!node.isNumber) {
                return failure("World state field '$field' must be a number")
            }
            val value = node.doubleValue()
            if (!value.isFinite()) {
                return failure("World state field '$field' must be finite")
            }
            return Result.Success(value)
        }

        private fun validatedNumber(value: Double, field: String): Result.Failure? =
            if (value.isFinite()) {
                null
            } else {
                failure("$field must be finite, got $value")
            }

        private fun validatedRange(
            value: Double,
            minimum: Double,
            maximum: Double,
            field: String,
        ): Result.Failure? = when {
            !value.isFinite() -> failure("$field must be finite, got $value")
            value < minimum || value > maximum -> failure(
                "$field must be in $minimum..$maximum, got $value",
            )
            else -> null
        }

        private fun failure(message: String, cause: Throwable? = null): Result.Failure =
            Result.Failure(OnCraftError.ValidationError(message, cause))
    }
}
