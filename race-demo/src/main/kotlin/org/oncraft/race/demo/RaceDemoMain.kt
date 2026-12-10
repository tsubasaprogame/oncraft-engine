package org.oncraft.race.demo

import java.io.IOException
import java.net.BindException
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.LockSupport
import kotlin.system.exitProcess
import org.oncraft.forza.telemetry.ForzaPresetJson
import org.oncraft.forza.telemetry.JoltPresetMapper
import org.oncraft.race.rules.RaceEvent
import org.oncraft.race.rules.RaceTicks

private const val DEFAULT_PORT = 4747
private const val TICKS_PER_SECOND = 60L
private const val TICK_NANOS = 1_000_000_000L / TICKS_PER_SECOND
private const val LOG_EVERY_TICKS = 300L

/**
 * Runnable vertical slice: Jolt race simulation -> [org.oncraft.render.api.RenderSnapshot] ->
 * loopback JSON Lines transport -> native wgpu client with a chase camera.
 *
 * It deliberately does not bootstrap `RootSlices` or content. Ctrl+C closes the server and the
 * simulation through the shutdown hook; closing the native window stops this process through the
 * launcher.
 */
fun main() {
    val port = configuredPort()
    val presetPath = configuredPresetPath()
    val botCount = configuredBotCount()
    val simulation = if (presetPath == null) {
        RaceDemoSimulation(botCount = botCount)
    } else {
        try {
            val preset = ForzaPresetJson.read(presetPath)
            val vehicle = JoltPresetMapper.toVehicleConfig(preset)
            println(
                "race-demo: telemetry preset '${presetPath}' mass=${preset.massAndDrag.mass.value} " +
                    "${preset.massAndDrag.mass.unit} power=${preset.engine.maxPower.value} " +
                    "${preset.engine.maxPower.unit} gears=${preset.drivetrain.gearRatios.size}",
            )
            RaceDemoSimulation(vehicleConfig = vehicle, botCount = botCount)
        } catch (error: Exception) {
            System.err.println("race-demo: cannot load preset '$presetPath': ${error.message}")
            exitProcess(2)
        }
    }
    val server = RaceDemoServer(port, simulation)

    try {
        server.start()
    } catch (error: BindException) {
        System.err.println(
            "race-demo: loopback port $port is already in use. " +
                "Stop the other bridge/client or pass -Doncraft.render.port=<port>.",
        )
        simulation.close()
        exitProcess(2)
    } catch (error: IOException) {
        System.err.println("race-demo: cannot open loopback port $port: ${error.message}")
        simulation.close()
        exitProcess(2)
    }

    println(
        "race-demo: track=${simulation.track.name} port=${server.localPort} " +
            "physics=${TICKS_PER_SECOND}Hz snapshots=${TICKS_PER_SECOND / RaceDemoSimulation.PUBLISH_EVERY_TICKS}Hz " +
            "laps=${simulation.rulesConfig.lapCount} bots=${simulation.botIds.size}",
    )
    println("race-demo: controls W/S throttle, A/D steer, Space handbrake, R reset")

    val running = AtomicBoolean(true)
    val loop = Thread(
        { runSimulationLoop(simulation, server, running) },
        "race-demo-sim",
    )
    Runtime.getRuntime().addShutdownHook(
        Thread(
            {
                running.set(false)
                server.close()
                loop.join(1_500L)
                simulation.close()
            },
            "race-demo-shutdown",
        ),
    )

    try {
        loop.start()
        loop.join()
    } finally {
        server.close()
        simulation.close()
    }
}

private fun runSimulationLoop(
    simulation: RaceDemoSimulation,
    server: RaceDemoServer,
    running: AtomicBoolean,
) {
    var nextTick = System.nanoTime()
    var lastLogTick = 0L
    while (running.get()) {
        val snapshot = simulation.stepTick()
        if (snapshot != null) {
            server.publish(snapshot)
        }
        for (event in simulation.drainRaceEvents()) {
            println("race-demo: race event $event")
            if (event is RaceEvent.CarFinished) {
                println("race-demo: standings ${formatStandings(simulation)}")
            }
        }
        if (simulation.tick - lastLogTick >= LOG_EVERY_TICKS) {
            lastLogTick = simulation.tick
            val input = simulation.currentInput
            val applied = simulation.appliedInput
            println(
                "race-demo: tick=${simulation.tick} phase=${simulation.racePhase} " +
                    "countdown=${simulation.countdownRemainingTicks} " +
                    "speed=${formatSpeed(simulation.speed)} " +
                    "throttle=${input.throttle} steer=${input.steer} " +
                    "appliedThrottle=${applied.throttle} appliedSteer=${applied.steer} " +
                    "next=${simulation.nextCheckpointId ?: "none"} laps=${simulation.lapsCompleted} " +
                    "lastLap=${RaceTicks.formatSeconds(simulation.lastLapTicks)}s " +
                    "bestLap=${RaceTicks.formatSeconds(simulation.bestLapTicks)}s " +
                    "bots=${simulation.botIds.size} finished=${simulation.playerFinished}",
            )
        }

        nextTick += TICK_NANOS
        val remaining = nextTick - System.nanoTime()
        if (remaining > 0L) {
            LockSupport.parkNanos(remaining)
        } else {
            // The loop fell behind; drop the backlog instead of sprinting to catch up.
            nextTick = System.nanoTime()
        }
    }
}

private fun configuredBotCount(): Int {
    val raw = System.getProperty("oncraft.race.bots")?.trim()
    if (raw.isNullOrEmpty()) {
        return 0
    }
    val bots = raw.toIntOrNull()
    if (bots == null || bots !in 0..RaceDemoSimulation.MAX_BOTS) {
        System.err.println(
            "race-demo: oncraft.race.bots must be 0..${RaceDemoSimulation.MAX_BOTS}, got '$raw'",
        )
        exitProcess(2)
    }
    return bots
}

private fun formatStandings(simulation: RaceDemoSimulation): String =
    simulation.standings.joinToString(prefix = "[", postfix = "]") { standing ->
        "${standing.rank}:${standing.carId}" +
            if (standing.finished) "(finish@${standing.finishTick})" else "(lap=${standing.lapsCompleted})"
    }

private fun configuredPresetPath(): Path? {
    val raw = System.getProperty("oncraft.race.preset")?.trim()
    if (raw.isNullOrEmpty()) {
        return null
    }
    return Path.of(raw)
}

private fun configuredPort(): Int {
    val raw = System.getProperty("oncraft.render.port")
    if (raw == null) {
        return DEFAULT_PORT
    }
    val port = raw.trim().toIntOrNull()
    if (port == null || port !in 1..65_535) {
        System.err.println("race-demo: oncraft.render.port must be 1..65535, got '$raw'")
        exitProcess(2)
    }
    return port
}

private fun formatSpeed(speed: Float): String = "%.1f".format(java.util.Locale.ROOT, speed)
