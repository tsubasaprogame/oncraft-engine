package org.oncraft.net.mode.demo

import org.oncraft.net.mode.NetworkClient
import org.oncraft.net.mode.NetworkHost
import org.oncraft.net.mode.WorldSnapshot
import org.oncraft.net.NetCommand
import java.io.PrintStream
import java.util.concurrent.TimeUnit

/**
 * Headless loopback demo for the host-authoritative network mode.
 *
 * Starts a host on an ephemeral port, connects `--clients` clients, sends deterministic input
 * scripts for `--ticks` ticks, prints sampled snapshots and the final checksum. Exits after the
 * script; it is not an endless dedicated server.
 */
class NetDemoCli(
    private val out: PrintStream = System.out,
    private val err: PrintStream = System.err,
) {
    fun run(args: Array<String>): Int {
        val options = try {
            parseOptions(args)
        } catch (error: IllegalArgumentException) {
            err.println("net-demo: ${error.message}")
            err.println(USAGE)
            return EXIT_USAGE
        }
        if (options.containsKey("help")) {
            out.println(USAGE)
            return EXIT_OK
        }

        val ticks = intOption(options, "ticks", DEFAULT_TICKS, 1, MAX_TICKS)
        val clients = intOption(options, "clients", DEFAULT_CLIENTS, 1, MAX_CLIENTS)
        val port = intOption(options, "port", 0, 0, 65_535)
        if (ticks == null || clients == null || port == null) return EXIT_USAGE
        val authToken = options["auth-token"]

        val liveClients = mutableListOf<NetworkClient>()
        var host: NetworkHost? = null
        return try {
            val boundHost = when (
                val bound = NetworkHost.bind(port = port, sharedSecret = authToken)
            ) {
                is org.oncraft.core.errors.Result.Failure -> {
                    err.println("net-demo: cannot bind host: ${bound.error.message}")
                    return EXIT_IO
                }
                is org.oncraft.core.errors.Result.Success -> bound.value
            }
            host = boundHost
            out.println(
                "net-demo: host=127.0.0.1:${boundHost.port} clients=$clients ticks=$ticks",
            )

            repeat(clients) { index ->
                val client = when (val connected = NetworkClient.connect(
                    playerId = "player-${index + 1}",
                    port = boundHost.port,
                    sharedSecret = authToken,
                )) {
                    is org.oncraft.core.errors.Result.Failure -> {
                        err.println("net-demo: cannot connect client: ${connected.error.message}")
                        return EXIT_IO
                    }
                    is org.oncraft.core.errors.Result.Success -> connected.value
                }
                liveClients += client
            }

            val ready = await(HANDSHAKE_TIMEOUT_MILLIS) {
                liveClients.forEach { it.poll() }
                boundHost.poll()
                liveClients.all { it.ready } && boundHost.readyPlayerIds.size == clients
            }
            check(ready) {
                "handshake did not complete: ready=${boundHost.readyPlayerIds} " +
                    "clients=${liveClients.map { it.ready }}"
            }

            val sampleEvery = maxOf(1, ticks / 4)
            for (tick in 1..ticks) {
                liveClients.forEachIndexed { index, client ->
                    client.sendInput(script(index, tick)).getOrThrow()
                }
                val inputsArrived = await(IO_TIMEOUT_MILLIS) {
                    boundHost.poll()
                    boundHost.pendingInputCount >= liveClients.size
                }
                check(inputsArrived) {
                    "inputs for tick $tick did not arrive " +
                        "(pending=${boundHost.pendingInputCount}/${liveClients.size})"
                }

                val report = boundHost.tick().getOrThrow()
                val delivered = await(IO_TIMEOUT_MILLIS) {
                    liveClients.forEach { it.poll() }
                    liveClients.all { it.latestSnapshot?.tick == report.tick }
                }
                check(delivered) {
                    "snapshot for tick ${report.tick} did not reach every client " +
                        liveClients.map { it.latestSnapshot?.tick }
                }

                if (tick == 1 || tick == ticks || tick % sampleEvery == 0) {
                    out.println(
                        "net-demo: tick=${report.tick} players=${report.players.size} " +
                            "accepted=${report.acceptedInputs} worldChecksum=${report.checksum}",
                    )
                    out.println("net-demo: state=${report.snapshot.state}")
                }
            }

            val finalSnapshot: WorldSnapshot = boundHost.worldSnapshot()
            check(finalSnapshot.tick == ticks.toLong()) {
                "final tick ${finalSnapshot.tick} does not match requested $ticks"
            }
            for (client in liveClients) {
                client.poll()
                val snapshot = client.latestSnapshot
                    ?: error("client ${client.playerId} received no snapshot")
                check(snapshot.tick == finalSnapshot.tick) {
                    "client ${client.playerId} stopped at tick ${snapshot.tick}"
                }
                check(snapshot.state == finalSnapshot.state) {
                    "client ${client.playerId} state diverged from the host"
                }
                out.println(
                    "net-demo: client=${client.playerId} snapshotTick=${snapshot.tick} " +
                        "checksum=${snapshot.checksum}",
                )
            }
            out.println(
                "net-demo: final tick=${finalSnapshot.tick} players=${finalSnapshot.players.size} " +
                    "worldChecksum=${finalSnapshot.checksum} " +
                    "stateChecksum=${finalSnapshot.stateChecksum}",
            )
            out.println("net-demo: ok")
            EXIT_OK
        } catch (error: Exception) {
            err.println("net-demo: ${error.message}")
            EXIT_FAILURE
        } finally {
            liveClients.forEach { runCatching { it.close() } }
            host?.close()
        }
    }

    private fun script(playerIndex: Int, tick: Int): List<NetCommand> {
        val phase = (tick + playerIndex * 7) % 30
        val thrust = when {
            phase < 18 -> "1"
            phase < 24 -> "0.25"
            else -> "0"
        }
        val turn = when ((tick / 5 + playerIndex) % 4) {
            0 -> "1"
            1 -> "0"
            2 -> "-0.5"
            else -> "-1"
        }
        val commands = mutableListOf(
            NetCommand("thrust", mapOf("amount" to thrust)),
            NetCommand("turn", mapOf("amount" to turn)),
        )
        if ((tick + playerIndex * 3) % 17 == 0) {
            commands += NetCommand("brake", mapOf("amount" to "0.5"))
        }
        return commands
    }

    private fun intOption(
        options: Map<String, String>,
        name: String,
        default: Int,
        minimum: Int,
        maximum: Int,
    ): Int? {
        val text = options[name] ?: return default
        val value = text.toIntOrNull()
        if (value == null || value !in minimum..maximum) {
            err.println("net-demo: --$name must be an integer in $minimum..$maximum")
            return null
        }
        return value
    }

    private fun await(timeoutMillis: Long, condition: () -> Boolean): Boolean {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (System.nanoTime() < deadline) {
            if (condition()) return true
            Thread.sleep(1)
        }
        return condition()
    }

    private fun parseOptions(args: Array<String>): Map<String, String> {
        val options = LinkedHashMap<String, String>()
        var index = 0
        while (index < args.size) {
            val token = args[index]
            if (token == "--help" || token == "-h") {
                options["help"] = "true"
                index++
                continue
            }
            if (!token.startsWith("--")) {
                throw IllegalArgumentException("unexpected argument '$token'")
            }
            val equals = token.indexOf('=')
            val key: String
            val value: String
            if (equals >= 0) {
                key = token.substring(2, equals)
                value = token.substring(equals + 1)
                index++
            } else {
                key = token.substring(2)
                if (index + 1 >= args.size) {
                    throw IllegalArgumentException("missing value for --$key")
                }
                value = args[index + 1]
                index += 2
            }
            if (key !in OPTION_NAMES) {
                throw IllegalArgumentException("unknown option --$key")
            }
            if (options.put(key, value) != null) {
                throw IllegalArgumentException("duplicate option --$key")
            }
        }
        return options
    }

    companion object {
        const val EXIT_OK = 0
        const val EXIT_FAILURE = 1
        const val EXIT_USAGE = 2
        const val EXIT_IO = 3

        private const val DEFAULT_TICKS = 120
        private const val DEFAULT_CLIENTS = 2
        private const val MAX_TICKS = 100_000
        private const val MAX_CLIENTS = 8
        private const val HANDSHAKE_TIMEOUT_MILLIS = 5_000L
        private const val IO_TIMEOUT_MILLIS = 5_000L

        private val OPTION_NAMES = setOf("ticks", "clients", "port", "auth-token")

        const val USAGE = """usage:
  oncraft-net-demo [--ticks 120] [--clients 2] [--port 0] [--auth-token TOKEN]

Start a host-authoritative loopback network session, connect the requested number of clients,
run a deterministic input script for the requested ticks, print snapshots and the final
checksum, then exit. `--port 0` (default) asks the OS for an ephemeral loopback port.
`--auth-token` enables the application-layer shared secret; this demo transport is plaintext,
so use the `:net-render-demo --tls` path or `:net-tls` APIs for encryption."""
    }
}
