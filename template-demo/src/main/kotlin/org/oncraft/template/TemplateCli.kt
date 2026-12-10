package org.oncraft.template

import java.io.IOException
import java.io.PrintStream
import java.net.BindException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.LockSupport

/**
 * CLI for the copyable template.
 *
 * Default mode starts the loopback render server and the deterministic 60 Hz loop. `--smoke` runs
 * a bounded non-graphical save/load round-trip and exits, so CI and a shell can verify the template
 * without a native window.
 */
class TemplateCli(
    private val out: PrintStream = System.out,
    private val err: PrintStream = System.err,
) {

    fun run(args: Array<String>): Int {
        val options = try {
            parse(args)
        } catch (error: IllegalArgumentException) {
            err.println("template-demo: ${error.message}")
            err.println(USAGE)
            return EXIT_USAGE
        }

        if (options.help) {
            out.print(USAGE)
            return EXIT_OK
        }

        return try {
            if (options.smoke) runSmoke(options) else runLive(options)
        } catch (error: IllegalArgumentException) {
            err.println("template-demo: ${error.message}")
            EXIT_USAGE
        } catch (error: Exception) {
            err.println("template-demo: ${error.message ?: error.javaClass.simpleName}")
            EXIT_FAILURE
        }
    }

    private fun runLive(options: Options): Int {
        val dbPath = options.db ?: defaultDbPath()
        val store = TemplateStore.open(dbPath)
        try {
            val simulation = if (options.load) {
                val loaded = store.loadLatest()
                if (loaded == null) {
                    err.println(
                        "template-demo: --load requested but '$dbPath' has no template snapshot. " +
                            "Run once without --load first.",
                    )
                    return EXIT_USAGE
                }
                out.println(
                    "template-demo: loaded tick=${loaded.tick} from ${store.path}",
                )
                TemplateSimulation.restore(loaded.world)
            } else {
                val fresh = TemplateSimulation.new(options.seed)
                store.resetAndCreate(fresh.world, options.seed)
                fresh
            }

            val server = TemplateServer(options.port, simulation)
            try {
                server.start()
            } catch (error: BindException) {
                err.println(
                    "template-demo: loopback port ${options.port} is already in use. " +
                        "Stop the other bridge/client or pass --port <port>.",
                )
                return EXIT_IO
            } catch (error: IOException) {
                err.println(
                    "template-demo: cannot open loopback port ${options.port}: ${error.message}",
                )
                return EXIT_IO
            }

            try {
                val diagnostics = simulation.diagnostics()
                out.println(
                    "template-demo: system=${TemplateScene.SYSTEM_ID} " +
                        "port=${server.localPort} db=${store.path} " +
                        "saveEvery=${options.saveEvery} tick=${diagnostics.tick} " +
                        "score=${diagnostics.score} pickups=${diagnostics.pickups} " +
                        "seed=${diagnostics.seed}",
                )
                out.println(
                    "template-demo: deterministic 60 Hz simulation, 30 Hz snapshots; " +
                        "render commands are read-only",
                )
                runLoop(simulation, server, store, options)
            } finally {
                server.close()
            }
        } finally {
            store.close()
        }
        return EXIT_OK
    }

    private fun runLoop(
        simulation: TemplateSimulation,
        server: TemplateServer,
        store: TemplateStore,
        options: Options,
    ) {
        val running = AtomicBoolean(true)
        val shutdownHook = Thread({ running.set(false) }, "template-demo-shutdown")
        Runtime.getRuntime().addShutdownHook(shutdownHook)

        val tickNanos = NANOS_PER_SECOND / TemplateSimulation.TICKS_PER_SECOND
        var nextTick = System.nanoTime()
        var lastLoggedTick = simulation.tickCount

        try {
            while (running.get() &&
                (options.ticks == 0L || simulation.tickCount < options.ticks)
            ) {
                val snapshot = simulation.stepTick()
                if (snapshot != null) {
                    server.publish(snapshot)
                }

                val tick = simulation.tickCount
                if (options.saveEvery > 0L && tick % options.saveEvery == 0L) {
                    store.save(tick, simulation.world)
                }

                if (tick - lastLoggedTick >= LOG_EVERY_TICKS) {
                    lastLoggedTick = tick
                    logDiagnostics(simulation, tick)
                }

                nextTick += tickNanos
                val remaining = nextTick - System.nanoTime()
                if (remaining > 0L) {
                    LockSupport.parkNanos(remaining)
                } else {
                    // The loop fell behind; drop the backlog instead of sprinting to catch up.
                    nextTick = System.nanoTime()
                }
            }

            val diagnostics = simulation.diagnostics()
            out.println(
                "template-demo: final tick=${diagnostics.tick} score=${diagnostics.score} " +
                    "pickups=${diagnostics.pickups} checksum=0x" +
                    java.lang.Long.toHexString(diagnostics.checksum) +
                    " db=${store.path}",
            )
        } finally {
            runCatching { Runtime.getRuntime().removeShutdownHook(shutdownHook) }
        }
    }

    private fun runSmoke(options: Options): Int {
        if (options.load) {
            throw IllegalArgumentException("--smoke recreates the template world; do not combine it with --load")
        }
        val ticks = if (options.ticks > 0L) options.ticks else DEFAULT_SMOKE_TICKS
        if (options.saveEvery <= 0L) {
            throw IllegalArgumentException("--smoke requires --save-every greater than zero")
        }
        if (options.saveEvery * 2L > ticks) {
            throw IllegalArgumentException(
                "--smoke requires --ticks >= 2 * --save-every " +
                    "(ticks=$ticks saveEvery=${options.saveEvery})",
            )
        }

        val dbPath = options.db ?: defaultSmokeDbPath()
        deleteDatabaseFiles(dbPath)

        val expected = simulate(options.seed, ticks)
        val splitTick = ((ticks / 2L) / options.saveEvery) * options.saveEvery

        val first = TemplateSimulation.new(options.seed)
        TemplateStore.open(dbPath).use { store ->
            store.resetAndCreate(first.world, options.seed)
            while (first.tickCount < splitTick) {
                first.stepTick()
                if (first.tickCount % options.saveEvery == 0L) {
                    store.save(first.tickCount, first.world)
                }
            }
        }

        val actual = TemplateStore.open(dbPath).use { store ->
            val loaded = store.loadLatest()
                ?: throw IllegalStateException("smoke DB has no latest snapshot: $dbPath")
            if (loaded.tick != splitTick) {
                throw IllegalStateException(
                    "smoke loaded tick ${loaded.tick}, expected $splitTick",
                )
            }
            val restored = TemplateSimulation.restore(loaded.world)
            while (restored.tickCount < ticks) {
                restored.stepTick()
            }
            SmokeResult(
                loadedTick = loaded.tick,
                diagnostics = restored.diagnostics(),
                entities = TemplateScene.entitiesFor(restored.world).size,
                snapshotTicks = store.info().snapshotTicks,
            )
        }

        if (actual.diagnostics != expected) {
            err.println(
                "template-demo: smoke failed: loaded run diverged from the uninterrupted run",
            )
            err.println("  expected=$expected")
            err.println("  actual  =${actual.diagnostics}")
            return EXIT_FAILURE
        }

        out.println(
            "template-demo: smoke ok system=${TemplateScene.SYSTEM_ID} " +
                "ticks=${actual.diagnostics.tick} loadedTick=${actual.loadedTick} " +
                "score=${actual.diagnostics.score} pickups=${actual.diagnostics.pickups} " +
                "spawned=${actual.diagnostics.spawned} collected=${actual.diagnostics.collected} " +
                "playerX=${actual.diagnostics.playerX} playerY=${actual.diagnostics.playerY} " +
                "entities=${actual.entities} " +
                "checksum=0x${java.lang.Long.toHexString(actual.diagnostics.checksum)} " +
                "snapshotTicks=${actual.snapshotTicks.joinToString(",")} " +
                "db=$dbPath",
        )
        return EXIT_OK
    }

    private fun simulate(seed: Long, ticks: Long): TemplateDiagnostics {
        val simulation = TemplateSimulation.new(seed)
        while (simulation.tickCount < ticks) {
            simulation.stepTick()
        }
        return simulation.diagnostics()
    }

    private fun logDiagnostics(simulation: TemplateSimulation, tick: Long) {
        val diagnostics = simulation.diagnostics()
        out.println(
            "template-demo: tick=$tick score=${diagnostics.score} " +
                "pickups=${diagnostics.pickups} " +
                "player=(${diagnostics.playerX},${diagnostics.playerY}) " +
                "collected=${diagnostics.collected} " +
                "checksum=0x${java.lang.Long.toHexString(diagnostics.checksum)}",
        )
    }

    private fun parse(args: Array<String>): Options {
        var db: Path? = systemProperty("oncraft.template.db")?.let { Paths.get(it) }
        var saveEvery = systemProperty("oncraft.template.saveEvery")?.let {
            parseLong(it, "--save-every/system property")
        } ?: DEFAULT_SAVE_EVERY
        var load = systemProperty("oncraft.template.load")?.let {
            it.toBooleanStrictOrNull()
                ?: throw IllegalArgumentException(
                    "oncraft.template.load must be true or false, got '$it'",
                )
        } ?: false
        var seed = TemplateWorld.DEFAULT_SEED
        var ticks = 0L
        var port = systemProperty("oncraft.render.port")?.let {
            parsePort(it, "oncraft.render.port")
        } ?: DEFAULT_PORT
        var smoke = false
        var help = false

        var index = 0
        while (index < args.size) {
            when (val argument = args[index]) {
                "--db" -> {
                    db = Paths.get(requireValue(args, index, argument))
                    index += 2
                }
                "--save-every" -> {
                    saveEvery = parseLong(requireValue(args, index, argument), argument)
                    index += 2
                }
                "--seed" -> {
                    seed = parseLong(requireValue(args, index, argument), argument)
                    index += 2
                }
                "--ticks" -> {
                    ticks = parseLong(requireValue(args, index, argument), argument)
                    index += 2
                }
                "--port" -> {
                    port = parsePort(requireValue(args, index, argument), argument)
                    index += 2
                }
                "--load" -> {
                    load = true
                    index += 1
                }
                "--smoke" -> {
                    smoke = true
                    index += 1
                }
                "--help", "-h" -> {
                    help = true
                    index += 1
                }
                else -> throw IllegalArgumentException("unknown argument '$argument'")
            }
        }

        if (saveEvery < 0L || saveEvery > MAX_SAVE_EVERY) {
            throw IllegalArgumentException(
                "--save-every must be in 0..$MAX_SAVE_EVERY, got $saveEvery",
            )
        }
        if (ticks < 0L || ticks > MAX_TICKS) {
            throw IllegalArgumentException("--ticks must be in 0..$MAX_TICKS, got $ticks")
        }
        if (smoke && ticks == 0L) {
            ticks = DEFAULT_SMOKE_TICKS
        }
        return Options(
            db = db,
            saveEvery = saveEvery,
            seed = seed,
            ticks = ticks,
            port = port,
            load = load,
            smoke = smoke,
            help = help,
        )
    }

    private fun requireValue(args: Array<String>, index: Int, option: String): String {
        if (index + 1 >= args.size) {
            throw IllegalArgumentException("$option requires a value")
        }
        return args[index + 1]
    }

    private fun parseLong(text: String, option: String): Long {
        val value = if (text.startsWith("0x") || text.startsWith("0X")) {
            text.substring(2).toLongOrNull(16)
        } else {
            text.toLongOrNull()
        }
        return value ?: throw IllegalArgumentException("$option must be an integer, got '$text'")
    }

    private fun parsePort(text: String, option: String): Int {
        val value = text.toIntOrNull()
            ?: throw IllegalArgumentException("$option must be an integer, got '$text'")
        if (value !in 0..65_535) {
            throw IllegalArgumentException("$option must be in 0..65535, got $value")
        }
        return value
    }

    private fun systemProperty(name: String): String? {
        val value = System.getProperty(name)?.trim()
        return if (value.isNullOrEmpty()) null else value
    }

    private fun deleteDatabaseFiles(path: Path) {
        val absolute = path.toAbsolutePath().normalize()
        for (suffix in DATABASE_SUFFIXES) {
            runCatching { Files.deleteIfExists(Paths.get(absolute.toString() + suffix)) }
        }
    }

    private fun defaultDbPath(): Path =
        Paths.get("template-demo", "build", ".run", "template.db").toAbsolutePath().normalize()

    private fun defaultSmokeDbPath(): Path =
        Paths.get("template-demo", "build", ".run", "template-smoke.db")
            .toAbsolutePath()
            .normalize()

    private data class Options(
        val db: Path?,
        val saveEvery: Long,
        val seed: Long,
        val ticks: Long,
        val port: Int,
        val load: Boolean,
        val smoke: Boolean,
        val help: Boolean,
    )

    private data class SmokeResult(
        val loadedTick: Long,
        val diagnostics: TemplateDiagnostics,
        val entities: Int,
        val snapshotTicks: List<Long>,
    )

    companion object {
        const val EXIT_OK = 0
        const val EXIT_FAILURE = 1
        const val EXIT_USAGE = 2
        const val EXIT_IO = 3

        private const val DEFAULT_PORT = 4747
        private const val DEFAULT_SAVE_EVERY = 60L
        private const val DEFAULT_SMOKE_TICKS = 240L
        private const val LOG_EVERY_TICKS = 120L
        private const val NANOS_PER_SECOND = 1_000_000_000L
        private const val MAX_TICKS = 10_000_000L
        private const val MAX_SAVE_EVERY = 10_000_000L

        private val DATABASE_SUFFIXES = listOf("", "-wal", "-shm", "-journal")

        val USAGE: String = """
            usage: oncraft-template-demo [options]

            Default mode serves the deterministic template over the loopback render TCP port.

            Options:
              --db <path>        SQLite pocket-world file
                                 (default template-demo/build/.run/template.db;
                                  smoke default template-demo/build/.run/template-smoke.db)
              --save-every N     save an ECS snapshot every N ticks; 0 disables (default 60)
              --load             restore the latest snapshot and continue from its tick
              --seed N           world seed for a fresh run (decimal or 0x...; default 0x7E473A119C0D5EED)
              --ticks N          bound the run to N ticks; 0 runs until stopped (default 0)
              --port P           render TCP port, 0 chooses an ephemeral port (default 4747)
              --smoke            bounded headless save/load round-trip; exits 0 on success
              --help             print this help

            System-property equivalents used by Start-OnCraftNative.ps1:
              -Doncraft.render.port=P
              -Doncraft.template.db=<path>
              -Doncraft.template.saveEvery=N
              -Doncraft.template.load=true

            Examples:
              .\gradlew.bat :template-demo:run --args="--save-every 60"
              .\gradlew.bat :template-demo:run --args="--load"
              .\gradlew.bat :template-demo:run --args="--smoke --ticks 240"
              .\play-template.bat
              .\play-template.bat -SmokeTest
        """.trimIndent() + "\n"
    }
}
