package org.oncraft.ironyard.demo

import java.io.IOException
import java.net.BindException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.LockSupport
import kotlin.system.exitProcess

private const val DEFAULT_PORT = 4747
private const val TICK_NANOS = 1_000_000_000L / IronYardDemoSimulation.TICK_RATE
private const val LOG_EVERY_TICKS = 300L

/**
 * Runnable port of IRON YARD • Derby Six: the original Spline scene script's
 * deterministic 2D demolition-derby simulation, published as schema-v1
 * snapshots with the additive `ironYardHud` channel to the native wgpu client.
 *
 * It deliberately does not bootstrap `RootSlices` or content. Ctrl+C closes the
 * server through the shutdown hook; closing the native window stops this
 * process through the launcher.
 */
fun main() {
    val port = configuredPort()
    val simulation = IronYardDemoSimulation()
    val server = IronYardDemoServer(port, simulation)

    try {
        server.start()
    } catch (error: BindException) {
        System.err.println(
            "iron-yard-demo: loopback port $port is already in use. " +
                "Stop the other bridge/client or pass -Doncraft.render.port=<port>.",
        )
        simulation.close()
        exitProcess(2)
    } catch (error: IOException) {
        System.err.println("iron-yard-demo: cannot open loopback port $port: ${error.message}")
        simulation.close()
        exitProcess(2)
    }

    println(
        "iron-yard-demo: port=${server.localPort} " +
            "physics=${IronYardDemoSimulation.TICK_RATE}Hz snapshots=${IronYardDemoSimulation.TICK_RATE}Hz",
    )
    println(
        "iron-yard-demo: controls W/S/A/D drive, Shift N₂O, Space handbrake, " +
            "R reset, P pause, garage UI actions over SET_IRON_YARD_INPUT",
    )

    val running = AtomicBoolean(true)
    val loop = Thread({ runSimulationLoop(simulation, server, running) }, "iron-yard-demo-sim")
    Runtime.getRuntime().addShutdownHook(
        Thread(
            {
                running.set(false)
                server.close()
                loop.join(1_500L)
                simulation.close()
            },
            "iron-yard-demo-shutdown",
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
    simulation: IronYardDemoSimulation,
    server: IronYardDemoServer,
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
            val player = state.cars[state.sel]
            println(
                "iron-yard-demo: tick=${simulation.tick} state=${state.state} mode=${state.mode} " +
                    "car=#${IronYardData.numbers[state.sel]} hp=${player.hp} " +
                    "round=${state.heat}/${state.round}",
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
