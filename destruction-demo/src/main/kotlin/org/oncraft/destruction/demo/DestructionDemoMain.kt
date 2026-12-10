package org.oncraft.destruction.demo

import java.io.IOException
import java.net.BindException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.LockSupport
import kotlin.system.exitProcess
import org.oncraft.physics.jolt.JoltRuntime

private const val DEFAULT_PORT = 4747
private const val TICKS_PER_SECOND = 60L
private const val TICK_NANOS = 1_000_000_000L / TICKS_PER_SECOND
private const val LOG_EVERY_TICKS = 120L

/**
 * Runnable destruction slice: Jolt breakable assembly -> [org.oncraft.render.api.RenderSnapshot]
 * -> loopback JSON Lines transport -> native wgpu client.
 *
 * The simulation runs a fixed script: ten heavy impulses at fixed ticks, then a fixed-cycle
 * reset. There is no manual control and no bootstrap/content/save dependency.
 */
fun main() {
    val port = configuredPort()
    val availability = JoltRuntime.availability()
    if (!availability.available) {
        System.err.println(
            "destruction-demo: Jolt Physics is unavailable: ${availability.reason ?: "unknown reason"}",
        )
        exitProcess(2)
    }

    val simulation = DestructionDemoSimulation()
    val server = DestructionDemoServer(port, simulation)

    try {
        server.start()
    } catch (error: BindException) {
        System.err.println(
            "destruction-demo: loopback port $port is already in use. " +
                "Stop the other bridge/client or pass -Doncraft.render.port=<port>.",
        )
        simulation.close()
        exitProcess(2)
    } catch (error: IOException) {
        System.err.println("destruction-demo: cannot open loopback port $port: ${error.message}")
        simulation.close()
        exitProcess(2)
    }

    println(
        "destruction-demo: assembly=${simulation.spec.assembly.id.name} port=${server.localPort} " +
            "physics=${TICKS_PER_SECOND}Hz " +
            "snapshots=${TICKS_PER_SECOND / DestructionDemoSimulation.PUBLISH_EVERY_TICKS}Hz " +
            "parts=${simulation.partCount} " +
            "impacts=${DestructionDemoSimulation.DEFAULT_IMPACT_SCHEDULE.size} " +
            "resetEvery=${DestructionDemoSimulation.CYCLE_TICKS}ticks",
    )
    println(
        "destruction-demo: automatic script, no manual controls; " +
            "parts detach in a fixed order and the assembly resets every cycle",
    )

    val running = AtomicBoolean(true)
    val loop = Thread(
        { runSimulationLoop(simulation, server, running) },
        "destruction-demo-sim",
    )
    Runtime.getRuntime().addShutdownHook(
        Thread(
            {
                running.set(false)
                server.close()
                loop.join(1_500L)
                simulation.close()
            },
            "destruction-demo-shutdown",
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
    simulation: DestructionDemoSimulation,
    server: DestructionDemoServer,
    running: AtomicBoolean,
) {
    var nextTick = System.nanoTime()
    var lastLogTick = 0L
    while (running.get()) {
        val snapshot = simulation.stepTick()
        if (snapshot != null) {
            server.publish(snapshot)
        }

        val diagnostics = simulation.diagnostics()
        if (diagnostics.tick - lastLogTick >= LOG_EVERY_TICKS) {
            lastLogTick = diagnostics.tick
            println(
                "destruction-demo: tick=${diagnostics.tick} " +
                    "attached=${diagnostics.attachedPartCount} " +
                    "detached=${diagnostics.detachedPartCount} " +
                    "lastImpact=${diagnostics.lastImpactPart?.name ?: "none"}" +
                    "@${diagnostics.lastImpactTick ?: "-"} " +
                    "events=${diagnostics.eventCount} resets=${diagnostics.resetCount}",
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

private fun configuredPort(): Int {
    val raw = System.getProperty("oncraft.render.port")
    if (raw == null) {
        return DEFAULT_PORT
    }
    val port = raw.trim().toIntOrNull()
    if (port == null || port !in 1..65_535) {
        System.err.println("destruction-demo: oncraft.render.port must be 1..65535, got '$raw'")
        exitProcess(2)
    }
    return port
}
