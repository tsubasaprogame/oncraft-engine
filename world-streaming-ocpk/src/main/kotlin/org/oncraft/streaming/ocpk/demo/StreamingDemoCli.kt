package org.oncraft.streaming.ocpk.demo

import java.io.PrintStream
import java.nio.file.Path

/**
 * CLI for the deterministic OCPK cell-streaming demo.
 *
 * Usage:
 * ```
 * :world-streaming-ocpk:run --ticks 60 --cells 9 --pack build/world-streaming-ocpk/demo-cells.ocpk
 * ```
 */
class StreamingDemoCli(
    private val out: PrintStream = System.out,
    private val err: PrintStream = System.err,
) {
    fun run(args: Array<String>): Int {
        val raw = try {
            parseOptions(args)
        } catch (error: IllegalArgumentException) {
            err.println("world-streaming-ocpk: ${error.message}")
            err.println(USAGE)
            return EXIT_USAGE
        }
        if (raw.containsKey("help")) {
            out.println(USAGE)
            return EXIT_OK
        }

        val ticks = intOption(raw, "ticks", DEFAULT_TICKS, 1, MAX_TICKS)
        val cells = intOption(raw, "cells", DEFAULT_CELLS, 1, MAX_CELLS)
        if (ticks == null || cells == null) return EXIT_USAGE

        val options = try {
            StreamingDemoOptions(
                ticks = ticks,
                cells = cells,
                pack = raw["pack"]?.let(Path::of) ?: DEFAULT_PACK,
            )
        } catch (error: IllegalArgumentException) {
            err.println("world-streaming-ocpk: ${error.message}")
            err.println(USAGE)
            return EXIT_USAGE
        }

        return try {
            val report = StreamingDemo.run(options)
            out.println(StreamingDemo.format(report))
            EXIT_OK
        } catch (error: Exception) {
            err.println(
                "world-streaming-ocpk: ${error.message ?: error::class.simpleName}",
            )
            EXIT_FAILURE
        }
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
            err.println("world-streaming-ocpk: --$name must be an integer in $minimum..$maximum")
            return null
        }
        return value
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
            val value: String
            if (equals >= 0) {
                key = token.substring(2, equals)
                value = token.substring(equals + 1)
                index += 1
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

        private const val DEFAULT_TICKS = 60
        private const val DEFAULT_CELLS = 9
        private const val MAX_TICKS = 100_000
        private const val MAX_CELLS = 255
        private val DEFAULT_PACK = Path.of("build", "world-streaming-ocpk", "demo-cells.ocpk")
        private val OPTION_NAMES = setOf("ticks", "pack", "cells")

        const val USAGE = """usage:
  oncraft-world-streaming-ocpk [--ticks 60] [--cells 9] [--pack PATH]

Generate a deterministic OCPK pack of cell payloads, drive WorldStreamer along a fixed line for
--ticks updates, pump the caller-driven OcpkCellSource and print loads, unloads, residents,
events, checksums and stats. --cells is an odd grid side length; LOD 0 and 1 are generated.
No renderer, GPU upload or background thread is involved."""
    }
}
