package org.oncraft.fps.demo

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
 * Runnable vertical slice: Jolt FPS arena -> RenderSnapshot -> loopback JSON
 * Lines -> native wgpu client with a first-person camera and viewmodel.
 *
 * It deliberately does not bootstrap `RootSlices` or content. Ctrl+C closes the
 * server and the world through the shutdown hook; closing the native window
 * stops this process through the launcher.
 */
fun main() {
    val port = configuredPort()
    val simulation = try {
        FpsDemoSimulation()
    } catch (error: Exception) {
        System.err.println("fps-demo: cannot create Jolt world: ${error.message}")
        exitProcess(2)
    }
    val server = FpsDemoServer(port, simulation)

    try {
        server.start()
    } catch (error: BindException) {
        System.err.println(
            "fps-demo: loopback port $port is already in use. " +
                "Stop the other bridge/client or pass -Doncraft.render.port=<port>.",
        )
        simulation.close()
        exitProcess(2)
    } catch (error: IOException) {
        System.err.println("fps-demo: cannot open loopback port $port: ${error.message}")
        simulation.close()
        exitProcess(2)
    }

    println(
        "fps-demo: arena=jolt port=${server.localPort} " +
            "physics=${TICKS_PER_SECOND}Hz snapshots=${TICKS_PER_SECOND}Hz",
    )
    println(
        "fps-demo: controls WASD move, mouse look, Space jump, Shift sprint, " +
            "Ctrl crouch, LMB fire, F reload, R reset",
    )

    val running = AtomicBoolean(true)
    val loop = Thread(
        { runSimulationLoop(simulation, server, running) },
        "fps-demo-sim",
    )
    Runtime.getRuntime().addShutdownHook(
        Thread(
            {
                running.set(false)
                server.close()
                loop.join(1_500L)
                simulation.close()
            },
            "fps-demo-shutdown",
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
    simulation: FpsDemoSimulation,
    server: FpsDemoServer,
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
                "fps-demo: tick=${state.tick} pos=${state.player.position} " +
                    "onGround=${state.player.onGround} ammo=${state.weapon.ammo} " +
                    "targets=${state.targets.count { it.alive }}/${state.targets.size}",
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
