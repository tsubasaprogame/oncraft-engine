package org.oncraft.net.prediction.demo

import org.oncraft.net.NetCommand
import org.oncraft.net.mode.NetworkWorld
import org.oncraft.net.mode.PlayerWorldState
import org.oncraft.net.prediction.PredictionConfig
import org.oncraft.net.prediction.PredictionEngine
import org.oncraft.net.prediction.PredictionStats
import org.oncraft.net.prediction.ReconcileOutcome
import java.util.ArrayDeque
import kotlin.system.exitProcess

/**
 * Deterministic, socket-free simulation parameters.
 *
 * Local input reaches the host after [inputDelayTicks] and snapshots reach the client after
 * [snapshotDelayTicks]. Every [dropEveryNthSnapshot]th produced snapshot is lost (`0` disables
 * loss). The caller loop is the only clock.
 */
data class PredictionSimulationConfig(
    val ticks: Int = 240,
    val inputDelayTicks: Int = 2,
    val snapshotDelayTicks: Int = 2,
    val dropEveryNthSnapshot: Int = 9,
    val warmupTicks: Int = 30,
    val positionTolerance: Double = 3.0,
) {
    init {
        require(ticks in 1..1_000_000) { "ticks must be in 1..1000000, got $ticks" }
        require(inputDelayTicks in 0..1_000) {
            "inputDelayTicks must be in 0..1000, got $inputDelayTicks"
        }
        require(snapshotDelayTicks in 0..1_000) {
            "snapshotDelayTicks must be in 0..1000, got $snapshotDelayTicks"
        }
        require(dropEveryNthSnapshot in 0..10_000) {
            "dropEveryNthSnapshot must be in 0..10000, got $dropEveryNthSnapshot"
        }
        require(warmupTicks in 0 until ticks) {
            "warmupTicks must be in 0..${ticks - 1}, got $warmupTicks"
        }
        require(positionTolerance.isFinite() && positionTolerance >= 0.0) {
            "positionTolerance must be finite and >= 0, got $positionTolerance"
        }
    }
}

/** Stable result of one headless prediction run. */
data class PredictionSimulationReport(
    val ticks: Int,
    val hostTick: Long,
    val predictedTick: Long,
    val snapshotsProduced: Int,
    val snapshotsDelivered: Int,
    val snapshotsDropped: Int,
    val reconciliations: Long,
    val maxLivePositionError: Double,
    val maxReconcilePositionError: Double,
    val finalLivePositionError: Double,
    val finalReconcilePositionError: Double,
    val stats: PredictionStats,
    val passed: Boolean,
) {
    fun toText(): String = buildString {
        append("net-prediction-demo:")
        append(" ticks=").append(ticks)
        append(" hostTick=").append(hostTick)
        append(" predictedTick=").append(predictedTick)
        append(" snapshotsProduced=").append(snapshotsProduced)
        append(" snapshotsDelivered=").append(snapshotsDelivered)
        append(" snapshotsDropped=").append(snapshotsDropped)
        append(" reconciliations=").append(reconciliations)
        append(" maxLivePositionError=").append(PredictionStats.metric(maxLivePositionError))
        append(" maxReconcilePositionError=")
        append(PredictionStats.metric(maxReconcilePositionError))
        append(" finalLivePositionError=")
        append(PredictionStats.metric(finalLivePositionError))
        append(" finalReconcilePositionError=")
        append(PredictionStats.metric(finalReconcilePositionError))
        append(" corrections=").append(stats.corrections)
        append(" historySize=").append(stats.historySize)
        append(" passed=").append(passed)
        append('\n').append("net-prediction-demo: stats ").append(stats.toText())
    }
}

/**
 * Headless host + predicting client over a scripted, deterministic network.
 *
 * The host is a plain [NetworkWorld]. Input frames are queued for delivery to the host; snapshots
 * are queued for delivery to the client and some are dropped. No socket, thread, wall clock or RNG
 * participates, so two runs with the same configuration produce identical reports.
 */
class PredictionSimulationDemo(
    private val config: PredictionSimulationConfig = PredictionSimulationConfig(),
) {
    private data class QueuedInput(
        val arrivalTick: Int,
        val commands: List<NetCommand>,
    )

    private data class QueuedSnapshot(
        val deliverTick: Int,
        val snapshot: org.oncraft.net.mode.WorldSnapshot,
    )

    fun run(): PredictionSimulationReport {
        val host = NetworkWorld()
        host.addPlayer(LOCAL_PLAYER).getOrThrow()
        host.addPlayer(REMOTE_PLAYER).getOrThrow()

        val engine = PredictionEngine(
            localPlayerId = LOCAL_PLAYER,
            config = PredictionConfig(),
        )
        val initial = engine.reconcile(host.snapshot()).getOrThrow()
        check(initial.outcome == ReconcileOutcome.INITIALIZED) {
            "initial reconcile must initialize, got ${initial.outcome}"
        }

        val pendingInputs = ArrayDeque<QueuedInput>()
        val pendingSnapshots = ArrayDeque<QueuedSnapshot>()

        var snapshotsProduced = 0
        var snapshotsDelivered = 0
        var snapshotsDropped = 0
        var reconciliations = 0L
        var maxLivePositionError = 0.0
        var maxReconcilePositionError = 0.0
        var finalLivePositionError = 0.0
        var finalReconcilePositionError = 0.0

        for (loopTick in 0 until config.ticks) {
            while (
                pendingSnapshots.isNotEmpty() &&
                pendingSnapshots.first().deliverTick <= loopTick
            ) {
                val item = pendingSnapshots.removeFirst()
                val result = engine.reconcile(item.snapshot).getOrThrow()
                if (result.outcome != ReconcileOutcome.IGNORED_OLD &&
                    result.outcome != ReconcileOutcome.IGNORED_DUPLICATE
                ) {
                    reconciliations += 1L
                }
                snapshotsDelivered += 1
                if (item.snapshot.tick >= config.warmupTicks.toLong() &&
                    result.errorAvailable
                ) {
                    maxReconcilePositionError = maxOf(
                        maxReconcilePositionError,
                        result.positionError,
                    )
                    finalReconcilePositionError = result.positionError
                }
            }

            val localCommands = localScript(engine.predictedTick)
            engine.applyLocalInput(localCommands).getOrThrow()
            pendingInputs.addLast(
                QueuedInput(loopTick + config.inputDelayTicks, localCommands),
            )

            host.applyCommands(REMOTE_PLAYER, remoteScript(host.tick)).getOrThrow()

            while (pendingInputs.isNotEmpty() && pendingInputs.first().arrivalTick <= loopTick) {
                val input = pendingInputs.removeFirst()
                host.applyCommands(LOCAL_PLAYER, input.commands).getOrThrow()
            }

            host.step().getOrThrow()
            val snapshot = host.snapshot()
            snapshotsProduced += 1
            val drop = config.dropEveryNthSnapshot > 0 &&
                snapshotsProduced % config.dropEveryNthSnapshot == 0
            if (drop) {
                snapshotsDropped += 1
            } else {
                pendingSnapshots.addLast(
                    QueuedSnapshot(loopTick + config.snapshotDelayTicks, snapshot),
                )
            }

            if (loopTick >= config.warmupTicks) {
                val live = livePositionError(engine.localPlayerState(), host)
                maxLivePositionError = maxOf(maxLivePositionError, live)
                finalLivePositionError = live
            }
        }

        // Deliver the remaining snapshots deterministically, even past the loop horizon.
        while (pendingSnapshots.isNotEmpty()) {
            val item = pendingSnapshots.removeFirst()
            val result = engine.reconcile(item.snapshot).getOrThrow()
            if (result.outcome != ReconcileOutcome.IGNORED_OLD &&
                result.outcome != ReconcileOutcome.IGNORED_DUPLICATE
            ) {
                reconciliations += 1L
            }
            snapshotsDelivered += 1
            if (result.errorAvailable) {
                maxReconcilePositionError = maxOf(maxReconcilePositionError, result.positionError)
                finalReconcilePositionError = result.positionError
            }
        }

        val stats = engine.stats()
        val passed = snapshotsProduced > 0 &&
            snapshotsDelivered > 0 &&
            (config.dropEveryNthSnapshot == 0 || snapshotsDropped > 0) &&
            reconciliations > 0L &&
            stats.corrections > 0L &&
            stats.historySize <= PredictionConfig.DEFAULT_HISTORY_TICKS &&
            maxLivePositionError <= config.positionTolerance &&
            maxReconcilePositionError <= config.positionTolerance &&
            finalLivePositionError <= config.positionTolerance &&
            finalReconcilePositionError <= config.positionTolerance

        return PredictionSimulationReport(
            ticks = config.ticks,
            hostTick = host.tick,
            predictedTick = engine.predictedTick,
            snapshotsProduced = snapshotsProduced,
            snapshotsDelivered = snapshotsDelivered,
            snapshotsDropped = snapshotsDropped,
            reconciliations = reconciliations,
            maxLivePositionError = maxLivePositionError,
            maxReconcilePositionError = maxReconcilePositionError,
            finalLivePositionError = finalLivePositionError,
            finalReconcilePositionError = finalReconcilePositionError,
            stats = stats,
            passed = passed,
        )
    }

    private fun livePositionError(predicted: PlayerWorldState?, host: NetworkWorld): Double {
        if (predicted == null) return 0.0
        val authoritative = host.snapshot().players.first { it.playerId == LOCAL_PLAYER }
        val dx = predicted.x - authoritative.x
        val dy = predicted.y - authoritative.y
        return StrictMath.sqrt(dx * dx + dy * dy)
    }

    companion object {
        const val LOCAL_PLAYER: String = "player-1"
        const val REMOTE_PLAYER: String = "player-2"

        fun localScript(tick: Long): List<NetCommand> {
            val phase = (tick % 90L).toInt()
            val thrust = when {
                phase < 50 -> "1"
                phase < 70 -> "0.5"
                else -> "0.1"
            }
            val turn = when ((tick / 12L % 6L).toInt()) {
                0 -> "0.0"
                1 -> "0.4"
                2 -> "0.8"
                3 -> "0.2"
                4 -> "-0.6"
                else -> "-0.2"
            }
            val commands = mutableListOf(
                NetCommand("thrust", mapOf("amount" to thrust)),
                NetCommand("turn", mapOf("amount" to turn)),
            )
            if (phase in 75..79) {
                commands += NetCommand("brake", mapOf("amount" to "0.5"))
            }
            return commands
        }

        fun remoteScript(tick: Long): List<NetCommand> {
            val phase = ((tick + 7L) % 74L).toInt()
            return listOf(
                NetCommand("thrust", mapOf("amount" to if (phase < 40) "0.8" else "0.2")),
                NetCommand("turn", mapOf("amount" to if (phase < 37) "-0.5" else "0.7")),
            )
        }
    }
}

private fun parsePositiveInt(name: String, value: String, minimum: Int): Int {
    val parsed = value.toIntOrNull() ?: error("$name must be an integer, got '$value'")
    require(parsed >= minimum) { "$name must be >= $minimum, got $parsed" }
    return parsed
}

fun main(args: Array<String>) {
    if (args.contains("--help")) {
        println(
            """
            Usage: oncraft-net-prediction-demo [options]
              --ticks <n>              loop ticks (default 240)
              --input-delay <n>        local input delivery delay (default 2)
              --snapshot-delay <n>     snapshot delivery delay (default 2)
              --drop-every <n>         drop every nth snapshot, 0 disables (default 9)
              --warmup <n>             ticks excluded from max-error tracking (default 30)
              --tolerance <units>      accepted max position error (default 3.0)
              --help                   this text
            """.trimIndent(),
        )
        return
    }
    var config = PredictionSimulationConfig()
    var index = 0
    while (index < args.size) {
        val name = args[index]
        if (index + 1 >= args.size) error("Missing value for $name")
        val value = args[index + 1]
        config = when (name) {
            "--ticks" -> config.copy(ticks = parsePositiveInt(name, value, 1))
            "--input-delay" -> config.copy(inputDelayTicks = parsePositiveInt(name, value, 0))
            "--snapshot-delay" -> config.copy(snapshotDelayTicks = parsePositiveInt(name, value, 0))
            "--drop-every" -> config.copy(dropEveryNthSnapshot = parsePositiveInt(name, value, 0))
            "--warmup" -> config.copy(warmupTicks = parsePositiveInt(name, value, 0))
            "--tolerance" -> config.copy(positionTolerance = value.toDouble())
            else -> error("Unknown option '$name'")
        }
        index += 2
    }
    require(config.warmupTicks < config.ticks) { "warmup must be below ticks" }
    val report = PredictionSimulationDemo(config).run()
    println(report.toText())
    if (!report.passed) exitProcess(1)
}
