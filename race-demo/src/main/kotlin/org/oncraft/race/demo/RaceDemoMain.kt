package org.oncraft.race.demo

import java.io.IOException
import java.net.BindException
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.LockSupport
import kotlin.system.exitProcess
import org.oncraft.forza.telemetry.ForzaPresetJson
import org.oncraft.forza.telemetry.JoltPresetMapper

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
    val simulation = if (presetPath == null) {
        RaceDemoSimulation()
    } else {
        try {
            val preset = ForzaPresetJson.read(presetPath)
            val vehicle = JoltPresetMapper.toVehicleConfig(preset)
            println(
                "race-demo: telemetry preset '${presetPath}' mass=${preset.massAndDrag.mass.value} " +
                    "${preset.massAndDrag.mass.unit} power=${preset.engine.maxPower.value} " +
                    "${preset.engine.maxPower.unit} gears=${preset.drivetrain.gearRatios.size}",
            )
            RaceDemoSimulation(vehicleConfig = vehicle)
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
            "physics=${TICKS_PER_SECOND}Hz snapshots=${TICKS_PER_SECOND / RaceDemoSimulation.PUBLISH_EVERY_TICKS}Hz",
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
        if (simulation.tick - lastLogTick >= LOG_EVERY_TICKS) {
            lastLogTick = simulation.tick
            val input = simulation.currentInput
            println(
                "race-demo: tick=${simulation.tick} speed=${formatSpeed(simulation.speed)} " +
                    "throttle=${input.throttle} steer=${input.steer} " +
                    "next=${simulation.nextCheckpointId ?: "none"} laps=${simulation.lapsCompleted}",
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
