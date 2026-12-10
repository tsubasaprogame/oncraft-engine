package org.oncraft.script.game.demo

import org.oncraft.core.errors.Result
import org.oncraft.net.mode.NetworkWorld
import org.oncraft.net.mode.NetworkWorldState
import org.oncraft.net.mode.PlayerWorldState
import org.oncraft.script.game.LuaWorldBridgeException
import org.oncraft.script.game.LuaWorldErrorCode
import org.oncraft.script.game.LuaWorldPlayer
import org.oncraft.script.game.LuaWorldRunner
import org.oncraft.script.game.LuaWorldStepResult
import org.oncraft.script.game.LuaWorldTickSummary

/**
 * Headless deterministic demo: three (or `players`) Lua-controlled agents drive toward the origin
 * inside a bounded arena for a caller-owned number of ticks.
 *
 * The script is an embedded fixture. It is still executed in the full sandbox: no `os`, `io`,
 * `require`, files or network, and only `thrust`/`turn`/`brake` commands are allowed.
 */
object LuaGameDemo {

    const val DEFAULT_TICKS: Int = 120
    const val DEFAULT_PLAYERS: Int = 3
    const val DEFAULT_SEED: Long = 2026L
    const val MAX_TICKS: Int = 100_000
    const val MAX_PLAYERS: Int = NetworkWorld.DEFAULT_MAX_PLAYERS

    const val SCRIPT_NAME: String = "lua-game-demo/steer.lua"

    /**
     * The demo fixture. `self` is the first call argument supplied by [LuaWorldRunner].
     *
     * Determinism notes: it uses only `host.tick`/`host.snapshot`, `math` (LuaJ), `tostring` and the
     * three allowlisted commands. It reads no clock and no RNG.
     */
    val SCRIPT: String = """
        -- Drive toward the origin and stay inside the arena.
        local ARENA = 35.0

        local function findSelf(state, self)
            for index = 1, #state.players do
                local candidate = state.players[index]
                if candidate.id == self then
                    return candidate
                end
            end
            return nil
        end

        local function clamp(value, low, high)
            if value < low then return low end
            if value > high then return high end
            return value
        end

        function think(self)
            local state = host.snapshot()
            local me = findSelf(state, self)
            if me == nil then
                return { action = "missing", tick = state.tick }
            end

            local dx = -me.x
            local dy = -me.y
            local distance = math.sqrt(dx * dx + dy * dy)
            local speed = math.sqrt(me.vx * me.vx + me.vy * me.vy)
            local headingCos = math.cos(me.heading)
            local headingSin = math.sin(me.heading)
            local cross = headingCos * dy - headingSin * dx

            local turn = 0.0
            if distance > 0.001 then
                turn = clamp(cross / distance * 2.0, -1.0, 1.0)
            end

            local closing = 0.0
            if distance > 0.001 then
                closing = (dx * me.vx + dy * me.vy) / distance
            end

            -- Desired speed shrinks with distance, so the agent spirals in instead of orbiting.
            local desiredSpeed = clamp(distance * 0.35, 0.0, 12.0)
            local thrust = 0.0
            local brake = 0.0
            if distance <= 1.0 then
                brake = 1.0
            elseif speed < desiredSpeed then
                thrust = clamp((desiredSpeed - speed) / 4.0, 0.25, 1.0)
            elseif speed > desiredSpeed + 2.0 then
                brake = 1.0
            elseif distance < 12.0 and closing > 6.0 then
                brake = 1.0
            end

            if math.abs(me.x) > ARENA or math.abs(me.y) > ARENA then
                thrust = 1.0
                brake = 0.0
            end

            if thrust > 0.0 then
                host.submit("thrust", { amount = tostring(thrust) })
            end
            if brake > 0.0 then
                host.submit("brake", { amount = tostring(brake) })
            end
            if math.abs(turn) > 0.0005 then
                host.submit("turn", { amount = tostring(turn) })
            end

            return {
                action = "steer",
                tick = state.tick,
                distance = distance,
            }
        end
    """.trimIndent()

    /** One sampled tick in the demo output. */
    data class Sample(
        val tick: Long,
        val checksum: String,
        val stateChecksum: String,
    )

    /** Deterministic demo result. */
    data class Report(
        val ticks: Int,
        val seed: Long,
        val playerIds: List<String>,
        val scriptVersion: String,
        val configVersion: String,
        val final: LuaWorldStepResult,
        val callCount: Int,
        val commandCount: Int,
        val samples: List<Sample>,
    ) {
        val finalTick: Long get() = final.tick
        val checksum: String get() = final.checksum
        val stateChecksum: String get() = final.stateChecksum
        val state: String get() = final.state
    }

    /**
     * Runs the demo. The same `(ticks, players, seed)` always produces the same state, checksums,
     * call count and command count on the same JVM.
     */
    fun run(
        ticks: Int = DEFAULT_TICKS,
        players: Int = DEFAULT_PLAYERS,
        seed: Long = DEFAULT_SEED,
    ): Result<Report> {
        if (ticks !in 0..MAX_TICKS) {
            return failure("ticks must be in 0..$MAX_TICKS, got $ticks")
        }
        if (players !in 1..MAX_PLAYERS) {
            return failure("players must be in 1..$MAX_PLAYERS, got $players")
        }

        val world = NetworkWorld(maxPlayers = players)
        when (val restored = world.restore(initialState(players))) {
            is Result.Failure -> return restored
            is Result.Success -> Unit
        }

        val specs = (1..players).map { index ->
            LuaWorldPlayer(
                playerId = "player-$index",
                scriptName = SCRIPT_NAME,
                scriptSource = SCRIPT,
                seed = seed,
                cadenceTicks = 1,
                entryPoint = "think",
            )
        }
        val runner = when (val created = LuaWorldRunner.create(world, specs)) {
            is Result.Failure -> return created
            is Result.Success -> created.value
        }
        val run = when (val result = runner.run(ticks)) {
            is Result.Failure -> return result
            is Result.Success -> result.value
        }

        return Result.Success(
            Report(
                ticks = ticks,
                seed = seed,
                playerIds = runner.playerIds,
                scriptVersion = runner.versions.scriptVersion,
                configVersion = runner.versions.configVersion,
                final = run.final,
                callCount = run.callCount,
                commandCount = run.commandCount,
                samples = samplesOf(run.tickSummaries, ticks),
            ),
        )
    }

    private fun samplesOf(
        summaries: List<LuaWorldTickSummary>,
        ticks: Int,
    ): List<Sample> {
        if (summaries.isEmpty()) return emptyList()
        val every = maxOf(1, ticks / 4)
        return summaries
            .filter { summary ->
                summary.tick == 1L || summary.tick == ticks.toLong() ||
                    summary.tick % every == 0L
            }
            .map { summary ->
                Sample(summary.tick, summary.checksum, summary.stateChecksum)
            }
    }

    private fun initialState(players: Int): NetworkWorldState =
        NetworkWorldState(tick = 0L, players = INITIAL_STATES.take(players))

    private val INITIAL_STATES: List<PlayerWorldState> = listOf(
        PlayerWorldState("player-1", -20.0, -10.0, 3.0, 1.0, 0.25),
        PlayerWorldState("player-2", 22.0, 8.0, -2.0, 2.0, 1.25),
        PlayerWorldState("player-3", 5.0, 24.0, 1.0, -3.0, -1.25),
        PlayerWorldState("player-4", -30.0, 20.0, 0.0, 0.0, -2.0),
        PlayerWorldState("player-5", 30.0, -20.0, -1.0, 1.0, 2.5),
        PlayerWorldState("player-6", 0.0, -30.0, 2.0, 2.0, 0.0),
        PlayerWorldState("player-7", 15.0, 15.0, -1.0, -1.0, 0.75),
        PlayerWorldState("player-8", -15.0, 15.0, 1.0, -1.0, -0.75),
    )

    private fun failure(message: String): Result.Failure = Result.Failure(
        LuaWorldBridgeException(LuaWorldErrorCode.CONFIG_INVALID, message),
    )
}
