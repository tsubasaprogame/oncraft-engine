package org.oncraft.forza.telemetry

import java.io.IOException
import java.io.PrintStream
import java.nio.file.Path
import java.util.Locale

/**
 * Small explicit CLI:
 *
 * ```
 * forza-telemetry --session sessions/race.jsonl --out presets/car.json
 * forza-telemetry --udp 5300 --out sessions/race.jsonl [--seconds 120] [--game FH5]
 * ```
 *
 * Exit codes: 0 success, 2 usage error, 3 input/IO error, 4 no usable frames.
 */
class ForzaTelemetryCli(
    private val out: PrintStream = System.out,
    private val err: PrintStream = System.err,
) {
    fun run(args: Array<String>): Int {
        val options = try {
            parseOptions(args)
        } catch (error: IllegalArgumentException) {
            err.println("forza-telemetry: ${error.message}")
            err.println(USAGE)
            return EXIT_USAGE
        }
        if (options.containsKey("help")) {
            out.println(USAGE)
            return EXIT_OK
        }

        val sessionPath = options["session"]
        val udpPort = options["udp"]
        val outputPath = options["out"]
        if (sessionPath == null && udpPort == null) {
            err.println("forza-telemetry: pass --session <jsonl> or --udp <port>")
            err.println(USAGE)
            return EXIT_USAGE
        }
        if (sessionPath != null && udpPort != null) {
            err.println("forza-telemetry: --session and --udp are mutually exclusive")
            return EXIT_USAGE
        }
        if (outputPath == null) {
            err.println("forza-telemetry: --out <path> is required")
            return EXIT_USAGE
        }

        return if (sessionPath != null) {
            analyseSession(Path.of(sessionPath), Path.of(outputPath), options)
        } else {
            recordUdp(udpPort!!.toIntOrNull(), Path.of(outputPath), options)
        }
    }

    private fun analyseSession(
        sessionPath: Path,
        outputPath: Path,
        options: Map<String, String>,
    ): Int {
        val warmupMs = options["warmup-ms"]?.toLongOrNull()
        if (options.containsKey("warmup-ms") && (warmupMs == null || warmupMs < 0L)) {
            err.println("forza-telemetry: --warmup-ms must be a non-negative integer")
            return EXIT_USAGE
        }

        val session = try {
            ForzaSessionReader.read(sessionPath, warmupMs ?: ForzaSessionReader.DEFAULT_WARMUP_MS)
        } catch (error: ForzaTelemetryException) {
            err.println("forza-telemetry: ${error.message}")
            return EXIT_INPUT
        } catch (error: IOException) {
            err.println("forza-telemetry: cannot read ${sessionPath}: ${error.message}")
            return EXIT_INPUT
        }
        if (session.frames.isEmpty()) {
            err.println("forza-telemetry: ${sessionPath} contains no frames")
            return EXIT_NO_FRAMES
        }

        val preset = try {
            ForzaPhysicsEstimator().estimate(session)
        } catch (error: RuntimeException) {
            err.println("forza-telemetry: estimator failed: ${error.message}")
            return EXIT_INPUT
        }
        try {
            ForzaPresetJson.write(preset, outputPath)
        } catch (error: IOException) {
            err.println("forza-telemetry: cannot write ${outputPath}: ${error.message}")
            return EXIT_INPUT
        }

        out.println(
            "forza-telemetry: session=${session.sourceName} frames=${session.frames.size} " +
                "analysed=${session.analysedFrameCount} laps=${session.laps.size} " +
                "warmupDropped=${session.droppedWarmupFrames} outOfOrder=${session.outOfOrderFrames}",
        )
        out.println(
            "forza-telemetry: power=${format(preset.engine.maxPower.value, 1)} hp " +
                "torque=${format(preset.engine.maxTorque.value, 1)} Nm " +
                "mass=${format(preset.massAndDrag.mass.value, 0)} kg " +
                "gears=${preset.drivetrain.gearRatios.size} " +
                "grip=${format(preset.tires.gripCoefficient.value, 2)} " +
                "wheelRadius=${format(preset.drivetrain.wheelRadius.value, 3)} m",
        )
        out.println("forza-telemetry: wrote ${outputPath.toAbsolutePath()} (schema v1)")
        return EXIT_OK
    }

    private fun recordUdp(
        port: Int?,
        outputPath: Path,
        options: Map<String, String>,
    ): Int {
        if (port == null || port !in 1..65_535) {
            err.println("forza-telemetry: --udp must be a port in 1..65535")
            return EXIT_USAGE
        }
        val seconds = options["seconds"]?.toDoubleOrNull()
        if (options.containsKey("seconds") && (seconds == null || seconds <= 0.0)) {
            err.println("forza-telemetry: --seconds must be a positive number")
            return EXIT_USAGE
        }
        val game = options["game"] ?: "FH5"
        if (game !in setOf("FH5", "FH6")) {
            err.println("forza-telemetry: --game must be FH5 or FH6")
            return EXIT_USAGE
        }

        val recorder = ForzaUdpRecorder(port, game)
        val hook = Thread({ recorder.close() }, "forza-telemetry-recorder-shutdown")
        Runtime.getRuntime().addShutdownHook(hook)
        return try {
            out.println(
                "forza-telemetry: recording UDP port $port -> $outputPath " +
                    if (seconds == null) "(Ctrl+C to stop)" else "for ${format(seconds, 1)} s",
            )
            val result = recorder.record(
                out = outputPath,
                durationMillis = seconds?.let { (it * 1_000.0).toLong() },
            )
            out.println(
                "forza-telemetry: recorded frames=${result.frames} " +
                    "rejected=${result.rejectedPackets} bytes=${result.bytes} " +
                    "duration=${format(result.durationMillis / 1_000.0, 1)} s",
            )
            EXIT_OK
        } catch (error: Exception) {
            err.println("forza-telemetry: UDP recording failed: ${error.message}")
            EXIT_INPUT
        } finally {
            recorder.close()
            runCatching { Runtime.getRuntime().removeShutdownHook(hook) }
        }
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
            if (key.isBlank()) {
                throw IllegalArgumentException("empty option name")
            }
            if (options.put(key, value) != null) {
                throw IllegalArgumentException("duplicate option --$key")
            }
        }
        return options
    }

    private fun format(value: Double, digits: Int): String =
        String.format(Locale.ROOT, "%.${digits}f", value)

    companion object {
        const val EXIT_OK = 0
        const val EXIT_USAGE = 2
        const val EXIT_INPUT = 3
        const val EXIT_NO_FRAMES = 4

        const val USAGE = """usage:
  forza-telemetry --session <session.jsonl> --out <preset.json> [--warmup-ms 2000]
  forza-telemetry --udp <port> --out <session.jsonl> [--seconds 120] [--game FH5|FH6]

Analyse a recorded Forza Horizon 5/6 coach JSONL session into a schema-v1 vehicle preset,
or record live Data Out UDP packets for later analysis."""
    }
}
