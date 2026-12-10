package org.oncraft.net.discovery

import org.oncraft.core.errors.Result
import java.io.PrintStream

/**
 * Headless LAN discovery console.
 *
 * ```text
 * oncraft-net-discovery --listen 3
 * oncraft-net-discovery --listen 5 --port 47470
 * ```
 *
 * Prints one line per room and exits. It is a diagnostic client only: use the printed `host` and
 * `port` with `--client` in `:net-render-demo`.
 */
class DiscoveryCli(
    private val out: PrintStream = System.out,
    private val err: PrintStream = System.err,
) {
    fun run(args: Array<String>): Int {
        val options = try {
            parseOptions(args)
        } catch (error: IllegalArgumentException) {
            err.println("net-discovery: ${error.message}")
            err.println(USAGE)
            return EXIT_USAGE
        }
        if (options.containsKey("help")) {
            out.println(USAGE)
            return EXIT_OK
        }
        val seconds = intOption(options, "listen", DEFAULT_SECONDS, 1, MAX_SECONDS) ?: return EXIT_USAGE
        val port = intOption(
            options,
            "port",
            LanBeacon.DEFAULT_PORT,
            1,
            65_535,
        ) ?: return EXIT_USAGE

        val discovery = when (val opened = LanDiscovery.open(port)) {
            is Result.Failure -> {
                err.println("net-discovery: cannot bind udp/${port}: ${opened.error.message}")
                return EXIT_IO
            }
            is Result.Success -> opened.value
        }
        discovery.use {
            out.println(
                "net-discovery: listening on udp=${discovery.port} for ${seconds * 1_000} ms",
            )
            var rooms = 0
            val listened = discovery.collect(seconds * 1_000) { room ->
                rooms += 1
                out.println(
                    "room name=${room.name} host=${room.host} port=${room.gamePort} " +
                        "players=${room.players}/${room.maxPlayers} " +
                        "tls=${onOff(room.tls)} auth=${onOff(room.authRequired)}",
                )
            }
            when (listened) {
                is Result.Failure -> {
                    err.println("net-discovery: listen failed: ${listened.error.message}")
                    return EXIT_IO
                }
                is Result.Success -> Unit
            }
            out.println("net-discovery: rooms=${listened.value}")
            if (rooms == 0) {
                out.println(
                    "net-discovery: no rooms heard; start a host with --announce " +
                        "and allow UDP ${LanBeacon.DEFAULT_PORT} through the firewall",
                )
            }
        }
        return EXIT_OK
    }

    private fun parseOptions(args: Array<String>): Map<String, String> {
        val options = LinkedHashMap<String, String>()
        var index = 0
        while (index < args.size) {
            val token = args[index]
            if (token == "--help" || token == "-h") {
                options["help"] = "true"
                index += 1
                continue
            }
            if (!token.startsWith("--")) {
                throw IllegalArgumentException("unexpected argument '$token'")
            }
            val equals = token.indexOf('=')
            val key: String
            val value: String?
            if (equals >= 0) {
                key = token.substring(2, equals)
                value = token.substring(equals + 1)
                index += 1
            } else {
                key = token.substring(2)
                if (key in FLAG_OPTIONS) {
                    value = null
                    index += 1
                } else {
                    if (index + 1 >= args.size) {
                        throw IllegalArgumentException("missing value for --$key")
                    }
                    value = args[index + 1]
                    index += 2
                }
            }
            if (key !in FLAG_OPTIONS && key !in VALUE_OPTIONS) {
                throw IllegalArgumentException("unknown option --$key")
            }
            if (key in FLAG_OPTIONS) {
                if (equals >= 0) throw IllegalArgumentException("--$key does not take a value")
                if (options.put(key, "true") != null) {
                    throw IllegalArgumentException("duplicate option --$key")
                }
            } else {
                if (options.put(key, value ?: "") != null) {
                    throw IllegalArgumentException("duplicate option --$key")
                }
            }
        }
        return options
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
            err.println("net-discovery: --$name must be an integer in $minimum..$maximum, got '$text'")
            return null
        }
        return value
    }

    private fun onOff(value: Boolean): String = if (value) "on" else "off"

    companion object {
        const val EXIT_OK = 0
        const val EXIT_IO = 1
        const val EXIT_USAGE = 2

        private const val DEFAULT_SECONDS = 3
        private const val MAX_SECONDS = 60

        private val FLAG_OPTIONS = setOf("help")
        private val VALUE_OPTIONS = setOf("listen", "port")

        const val USAGE: String = """usage:
  oncraft-net-discovery --listen SECONDS [--port P]
  oncraft-net-discovery --help

Options:
  --listen SECONDS  how long to listen for room announcements (1..60, default 3)
  --port P          UDP discovery port (default ${LanBeacon.DEFAULT_PORT})
  --help            print this help

Rooms are announced by a host running `:net-render-demo --host --announce`.
Connect with `:net-render-demo --client --connect HOST --host-port PORT`.
"""
    }
}
