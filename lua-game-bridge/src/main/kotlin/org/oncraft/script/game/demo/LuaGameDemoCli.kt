package org.oncraft.script.game.demo

import org.oncraft.core.errors.Result
import java.io.PrintStream

/**
 * CLI for `:lua-game-bridge:run`.
 *
 * Options:
 * ```
 * --ticks <n>    caller-owned ticks (default 120, 0..100000)
 * --players <n>  Lua-controlled players (default 3, 1..8)
 * --seed <n>     deterministic sandbox seed (default 2026)
 * --smoke        run twice and verify identical checksums, then exit 0
 * --help         usage
 * ```
 */
class LuaGameDemoCli(
    private val out: PrintStream = System.out,
    private val err: PrintStream = System.err,
) {
    fun run(args: Array<String>): Int {
        val options = try {
            parse(args)
        } catch (error: IllegalArgumentException) {
            err.println("lua-game-demo: ${error.message}")
            err.println(USAGE)
            return EXIT_USAGE
        }
        if (options.help) {
            out.println(USAGE)
            return EXIT_OK
        }

        val first = when (val result = LuaGameDemo.run(options.ticks, options.players, options.seed)) {
            is Result.Failure -> {
                err.println("lua-game-demo: ${result.error.message}")
                return EXIT_FAILURE
            }
            is Result.Success -> result.value
        }
        printReport(first)

        if (!options.smoke) return EXIT_OK

        val second = when (val result = LuaGameDemo.run(options.ticks, options.players, options.seed)) {
            is Result.Failure -> {
                err.println("lua-game-demo: ${result.error.message}")
                return EXIT_FAILURE
            }
            is Result.Success -> result.value
        }
        if (second.checksum != first.checksum ||
            second.stateChecksum != first.stateChecksum ||
            second.state != first.state ||
            second.callCount != first.callCount ||
            second.commandCount != first.commandCount
        ) {
            err.println("lua-game-demo: smoke mismatch between identical runs")
            return EXIT_FAILURE
        }
        out.println("lua-game-demo: smoke deterministic checksums match")
        out.println("lua-game-demo: ok")
        return EXIT_OK
    }

    private fun printReport(report: LuaGameDemo.Report) {
        out.println(
            "lua-game-demo: ticks=${report.ticks} players=${report.playerIds.size} " +
                "seed=${report.seed}",
        )
        out.println("lua-game-demo: scriptVersion=${report.scriptVersion}")
        out.println("lua-game-demo: configVersion=${report.configVersion}")
        report.samples.forEach { sample ->
            out.println(
                "lua-game-demo: tick=${sample.tick} checksum=${sample.checksum} " +
                    "stateChecksum=${sample.stateChecksum}",
            )
        }
        out.println(
            "lua-game-demo: final tick=${report.finalTick} players=${report.playerIds.size} " +
                "calls=${report.callCount} commands=${report.commandCount} " +
                "worldChecksum=${report.checksum} stateChecksum=${report.stateChecksum}",
        )
        out.println("lua-game-demo: state=${report.state}")
        out.println("lua-game-demo: ok")
    }

    private fun parse(args: Array<String>): Options {
        val options = Options()
        val seen = mutableSetOf<String>()
        var index = 0
        while (index < args.size) {
            val token = args[index]
            if (token == "--help" || token == "-h") {
                options.help = true
                index++
                continue
            }
            if (token == "--smoke") {
                if (!seen.add("smoke")) {
                    throw IllegalArgumentException("duplicate option --smoke")
                }
                options.smoke = true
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
            if (key !in VALUED_OPTIONS) {
                throw IllegalArgumentException("unknown option --$key")
            }
            if (!seen.add(key)) {
                throw IllegalArgumentException("duplicate option --$key")
            }
            when (key) {
                "ticks" -> options.ticks = intInRange(key, value, 0, LuaGameDemo.MAX_TICKS)
                "players" -> options.players = intInRange(key, value, 1, LuaGameDemo.MAX_PLAYERS)
                "seed" -> options.seed = value.toLongOrNull()
                    ?: throw IllegalArgumentException("--seed must be a 64-bit integer")
            }
        }
        return options
    }

    private fun intInRange(name: String, value: String, minimum: Int, maximum: Int): Int {
        val parsed = value.toIntOrNull()
            ?: throw IllegalArgumentException("--$name must be an integer")
        if (parsed !in minimum..maximum) {
            throw IllegalArgumentException("--$name must be in $minimum..$maximum")
        }
        return parsed
    }

    private class Options {
        var ticks: Int = LuaGameDemo.DEFAULT_TICKS
        var players: Int = LuaGameDemo.DEFAULT_PLAYERS
        var seed: Long = LuaGameDemo.DEFAULT_SEED
        var smoke: Boolean = false
        var help: Boolean = false
    }

    companion object {
        const val EXIT_OK: Int = 0
        const val EXIT_FAILURE: Int = 1
        const val EXIT_USAGE: Int = 2

        private val VALUED_OPTIONS = setOf("ticks", "players", "seed")

        val USAGE: String = """
            usage:
              oncraft-lua-game-demo [--ticks 120] [--players 3] [--seed 2026] [--smoke]

            Run a deterministic Lua -> NetworkWorld demo: embed the sandboxed steering fixture,
            call it every tick for the requested number of ticks, apply only allowlisted
            thrust/turn/brake commands and print checksums. --smoke runs the same input twice and
            verifies that every checksum matches before exiting 0.
        """.trimIndent()
    }
}
