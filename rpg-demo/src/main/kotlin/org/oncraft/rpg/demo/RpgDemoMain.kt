package org.oncraft.rpg.demo

import java.io.IOException
import java.net.BindException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.LockSupport
import kotlin.system.exitProcess

private const val DEFAULT_PORT = 4747
private const val TICKS_PER_SECOND = 60L
private const val TICK_NANOS = 1_000_000_000L / TICKS_PER_SECOND
private const val LOG_EVERY_TICKS = 300L

/**
 * Runnable original RPG vertical slice: Cinderwatch escape -> Thornvale road
 * -> the Spear Gate of Alderwatch, published as schema-v1 snapshots with the
 * additive `rpgHud` channel to the native wgpu client.
 *
 * It deliberately does not bootstrap `RootSlices` or content. Ctrl+C closes the
 * server and the world through the shutdown hook; closing the native window
 * stops this process through the launcher.
 */
fun main() {
    val port = configuredPort()
    val simulation = try {
        RpgDemoSimulation()
    } catch (error: Exception) {
        System.err.println("rpg-demo: cannot create Jolt world: ${error.message}")
        exitProcess(2)
    }
    val server = RpgDemoServer(port, simulation)

    try {
        server.start()
    } catch (error: BindException) {
        System.err.println(
            "rpg-demo: loopback port $port is already in use. " +
                "Stop the other bridge/client or pass -Doncraft.render.port=<port>.",
        )
        simulation.close()
        exitProcess(2)
    } catch (error: IOException) {
        System.err.println("rpg-demo: cannot open loopback port $port: ${error.message}")
        simulation.close()
        exitProcess(2)
    }

    println(
        "rpg-demo: world=cinderwatch-to-alderwatch port=${server.localPort} " +
            "physics=${TICKS_PER_SECOND}Hz snapshots=${TICKS_PER_SECOND}Hz",
    )
    println(
        "rpg-demo: controls WASD move, mouse look, Space jump, Shift sprint, " +
            "LMB sword, RMB/Q spell, E interact, R reset",
    )

    val running = AtomicBoolean(true)
    val loop = Thread(
        { runSimulationLoop(simulation, server, running) },
        "rpg-demo-sim",
    )
    Runtime.getRuntime().addShutdownHook(
        Thread(
            {
                running.set(false)
                server.close()
                loop.join(1_500L)
                simulation.close()
            },
            "rpg-demo-shutdown",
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
    simulation: RpgDemoSimulation,
    server: RpgDemoServer,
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
            val state = simulation.currentSnapshot()
            println(
                "rpg-demo: tick=${state.tick} pos=${state.playerPosition} " +
                    "phase=${state.phase} quest=${state.questStep}/${state.questStepCount} " +
                    "hp=${state.health}/${state.maxHealth} " +
                    "raiders=${state.enemies.count { it.alive }}/${state.enemies.size}",
            )
        }
        nextTick += TICK_NANOS
        val now = System.nanoTime()
        if (nextTick < now - TICK_NANOS) {
            nextTick = now
        } else {
            LockSupport.parkNanos(nextTick - now)
        }
    }
}

private fun configuredPort(): Int =
    System.getProperty("oncraft.render.port")?.toIntOrNull()?.takeIf { it in 1..65535 }
        ?: DEFAULT_PORT
