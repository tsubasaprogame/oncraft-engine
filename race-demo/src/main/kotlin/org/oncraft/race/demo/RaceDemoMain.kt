package org.oncraft.race.demo

import java.io.IOException
import java.net.BindException
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.LockSupport
import kotlin.system.exitProcess
import org.oncraft.forza.telemetry.ForzaPresetJson
import org.oncraft.forza.telemetry.JoltPresetMapper
import org.oncraft.physics.jolt.JoltVehicleConfig
import org.oncraft.race.rules.RaceEvent
import org.oncraft.race.rules.RaceTicks

private const val DEFAULT_PORT = 4747
private const val TICKS_PER_SECOND = 60L
private const val TICK_NANOS = 1_000_000_000L / TICKS_PER_SECOND
internal const val LOG_EVERY_TICKS = 300L

/**
 * Whether the periodic diagnostic line is due at [tick], given the [lastLogTick]
 * that was already reported. A race reset rewinds `simulation.tick`; without the
 * rewind branch a `lastLogTick` ahead of the new tick would suppress diagnostics
 * until the old tick value is reached again.
 */
internal fun shouldLogDiagnostic(tick: Long, lastLogTick: Long): Boolean =
    tick < lastLogTick || tick - lastLogTick >= LOG_EVERY_TICKS

/**
 * Runnable vertical slice: Jolt race simulation -> [org.oncraft.render.api.RenderSnapshot] ->
 * loopback JSON Lines transport -> native wgpu client with a chase camera.
 *
 * It deliberately does not bootstrap `RootSlices` or content. Ctrl+C closes the server and the
 * simulation through the shutdown hook; closing the native window stops this process through the
 * launcher.
 */
fun main(args: Array<String>) {
    val modelConfig = try {
        RaceModelConfigParser.parse(args.toList())
    } catch (error: RaceModelConfigException) {
        System.err.println("race-demo: ${error.message}")
        exitProcess(2)
    }
    val port = configuredPort()
    val presetPath = configuredPresetPath()
    val botCount = configuredBotCount()
    val track = modelConfig.track?.track ?: RaceDemoTrack.create()
    val botWaypoints = modelConfig.track?.waypoints.orEmpty()
    val simulation = if (presetPath == null) {
        // An `oncraft.race-car` spec supplies the vehicle physics when no
        // telemetry preset overrides it; without both, defaults are unchanged.
        val vehicleConfig = modelConfig.car?.toJoltVehicleConfig() ?: JoltVehicleConfig()
        RaceDemoSimulation(
            track = track,
            vehicleConfig = vehicleConfig,
            botCount = botCount,
            modelConfig = modelConfig,
            botWaypoints = botWaypoints,
        )
    } else {
        try {
            val preset = ForzaPresetJson.read(presetPath)
            val vehicle = JoltPresetMapper.toVehicleConfig(preset)
            println(
                "race-demo: telemetry preset '${presetPath}' mass=${preset.massAndDrag.mass.value} " +
                    "${preset.massAndDrag.mass.unit} power=${preset.engine.maxPower.value} " +
                    "${preset.engine.maxPower.unit} gears=${preset.drivetrain.gearRatios.size}",
            )
            RaceDemoSimulation(
                track = track,
                vehicleConfig = vehicle,
                botCount = botCount,
                modelConfig = modelConfig,
                botWaypoints = botWaypoints,
            )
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
    if (!modelConfig.isEmpty) {
        val registrations = modelConfig.registrations()
        if (registrations.isNotEmpty()) {
            println(
                "race-demo: models " + registrations.joinToString(" ") { registration ->
                    "${registration.id}=${registration.path}"
                },
            )
            println(
                "race-demo: native model args " +
                    modelConfig.nativeModelArguments().joinToString(" "),
            )
        }
        modelConfig.manifest?.let { manifest ->
            println(
                "race-demo: manifest=${manifest.sourcePath ?: "<memory>"} " +
                    "manifestWheels=${manifest.wheels.size} " +
                    "manifestWheelModels=${manifest.wheelModels.size}",
            )
        }
        modelConfig.car?.let { car ->
            val stage = car.damageStageFor(modelConfig.healthRatio)
            println(
                "race-demo: car=${car.id} livery=${modelConfig.liveryId ?: car.defaultLivery} " +
                    "health=${"%.2f".format(java.util.Locale.ROOT, modelConfig.healthRatio)} " +
                    "stage=${stage.id}",
            )
        }
        modelConfig.track?.let { loaded ->
            println(
                "race-demo: trackPackage=${loaded.sourcePath ?: "<memory>"} " +
                    "checkpoints=${loaded.track.orderedCheckpoints.size} " +
                    "waypoints=${loaded.waypoints.size} " +
                    "terrainSamples=${loaded.track.terrain?.sampleCount ?: 0}",
            )
        }
        modelConfig.world.takeUnless { it.isEmpty }?.let { world ->
            world.manifest?.let { manifest ->
                val bounds = manifest.bounds?.let { box ->
                    "[${box.min.x},${box.min.y},${box.min.z}].." +
                        "[${box.max.x},${box.max.y},${box.max.z}]"
                }
                println(
                    "race-demo: worldManifest=${manifest.sourcePath ?: "<memory>"} " +
                        "file=${manifest.file} name=${manifest.name ?: "?"} " +
                        "origin=${manifest.origin} bounds=${bounds ?: "?"} " +
                        "draws=${manifest.draws ?: "?"} triangles=${manifest.triangles ?: "?"}",
                )
            }
            world.model?.let { path ->
                println(
                    "race-demo: world model=$path " +
                        "position=${world.position.x},${world.position.y},${world.position.z} " +
                        "yawDegrees=${world.yawDegrees} scale=${world.scale}",
                )
            }
        }
    }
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
        if (shouldLogDiagnostic(simulation.tick, lastLogTick)) {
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
