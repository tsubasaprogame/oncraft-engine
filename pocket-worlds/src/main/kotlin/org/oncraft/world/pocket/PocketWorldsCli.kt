package org.oncraft.world.pocket

import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import org.oncraft.world.db.WorldDatabase

/**
 * Headless deterministic pocket-world demo.
 *
 * Usage:
 * ```text
 * :pocket-worlds:run --world <id> --ticks N [--db path] [--smoke]
 * ```
 *
 * The demo creates a small ECS world, snapshots it at ticks `0`, `N/2` and `N`, writes ordered cells
 * and commands, closes the database, reopens it and restores the latest snapshot. It prints entity
 * and component counts plus deterministic logical checksums. The world is recreated on each run, so
 * repeated runs with the same arguments produce identical output.
 */
object PocketWorldsCli {

    private const val DEFAULT_TICKS = 20
    private const val MAX_TICKS = 100_000

    /** CLI entry point returning a process exit code. */
    fun run(args: Array<String>, out: PrintStream = System.out, err: PrintStream = System.err): Int {
        val options = try {
            parse(args)
        } catch (error: IllegalArgumentException) {
            err.println("error=${error.message}")
            err.println(usage())
            return 2
        }

        if (options.help) {
            out.print(usage())
            return 0
        }

        return try {
            execute(options, out)
            0
        } catch (error: Exception) {
            err.println("error=${error.message ?: error.javaClass.simpleName}")
            2
        }
    }

    private fun execute(options: Options, out: PrintStream) {
        val worldId = PocketWorldId(options.world)
        val dbPath = options.db ?: defaultDbPath(worldId)
        Files.createDirectories(dbPath.toAbsolutePath().normalize().parent)

        val expectedPayload: String
        val expectedInfo: PocketWorldInfo
        val expectedChecksums: PocketWorldChecksums
        val expectedEntities: Int
        val expectedSlotCount: Int
        val expectedComponentCounts: List<Pair<String, Int>>

        WorldDatabase.open(dbPath).use { database ->
            // A demo run owns its world id; recreate it so repeated runs are deterministic.
            if (database.getWorld(worldId.value) != null) {
                database.deleteWorld(worldId.value)
            }

            val repository = PocketWorldRepository(database, PocketDemoWorld.codec())
            val meta = PocketWorldMeta(
                id = worldId,
                name = "Pocket ${worldId.value}",
                seed = 0x5EED_1234L,
                createdTick = 0L,
                metadata = mapOf(
                    "generator" to "pocket-demo",
                    "schema" to "1",
                ),
            )

            val milestones = PocketDemoWorld.snapshotTicks(options.ticks)
            val world = PocketDemoWorld.create()
            repository.createWithSnapshot(meta, tick = 0L, world = world)
            for (tick in 1..options.ticks) {
                PocketDemoWorld.advance(world, tick.toLong())
                if (tick.toLong() in milestones) {
                    repository.saveSnapshot(worldId, tick.toLong(), world)
                }
            }

            val lastTick = milestones.last()
            for ((cellX, cellZ, lod) in CELLS) {
                repository.putCell(
                    worldId = worldId,
                    cellX = cellX,
                    cellZ = cellZ,
                    lod = lod,
                    payload = "cell:$cellX:$cellZ:$lod:tick=$lastTick".toByteArray(Charsets.UTF_8),
                    updatedTick = lastTick,
                )
            }

            for (tick in milestones) {
                for (sequence in 0L..1L) {
                    repository.appendCommand(
                        worldId = worldId,
                        tick = tick,
                        sequence = sequence,
                        payload = "command:$tick:$sequence".toByteArray(Charsets.UTF_8),
                    )
                }
            }

            expectedInfo = repository.info(worldId)
            expectedChecksums = repository.checksums(worldId)
            val latest = repository.latestSnapshot(worldId)
                ?: throw IllegalStateException("Demo world has no latest snapshot")
            expectedPayload = latest.payload
            val restored = repository.loadSnapshot(worldId, latest.tick)
            val encoded = PocketDemoWorld.codec().saveToString(restored)
            if (encoded != expectedPayload) {
                throw IllegalStateException("In-process snapshot round trip is not byte-identical")
            }
            expectedEntities = restored.aliveCount
            expectedSlotCount = restored.slotCount()
            expectedComponentCounts = componentCounts(restored)
        }

        WorldDatabase.open(dbPath).use { database ->
            val repository = PocketWorldRepository(database, PocketDemoWorld.codec())
            val info = repository.info(worldId)
            val checksums = repository.checksums(worldId)
            val latest = repository.latestSnapshot(worldId)
                ?: throw IllegalStateException("Reopened world has no latest snapshot")
            val restored = repository.loadSnapshot(worldId, latest.tick)

            if (info != expectedInfo) {
                throw IllegalStateException("Reopened world info differs from the saved world")
            }
            if (checksums != expectedChecksums) {
                throw IllegalStateException("Reopened logical checksums differ from the saved world")
            }
            if (latest.payload != expectedPayload) {
                throw IllegalStateException("Reopened latest snapshot payload differs")
            }
            if (restored.aliveCount != expectedEntities ||
                restored.slotCount() != expectedSlotCount ||
                componentCounts(restored) != expectedComponentCounts
            ) {
                throw IllegalStateException("Reopened ECS world differs from the saved world")
            }

            val text = buildString {
                append("pocket-worlds\n")
                append("db=").append(dbPath.toAbsolutePath().normalize()).append('\n')
                append("world=").append(worldId.value).append('\n')
                append("ticks=").append(options.ticks).append('\n')
                append("snapshot-ticks=")
                    .append(info.snapshotTicks.joinToString(","))
                    .append('\n')
                append("entities=").append(restored.aliveCount).append('\n')
                append("slots=").append(restored.slotCount()).append('\n')
                append("free-slots=")
                    .append(restored.freeSlots().joinToString(",") { it.toString() })
                    .append('\n')
                append("components=")
                    .append(
                        componentCounts(restored).joinToString(",") { (key, count) ->
                            "${simpleName(key)}=$count"
                        },
                    )
                    .append('\n')
                append(checksums.toText()).append('\n')
                append("info:\n").append(info.toText()).append('\n')
                append("restored=exact\n")
                if (options.smoke) {
                    append("smoke=ok\n")
                }
            }
            out.print(text)
        }
    }

    private fun componentCounts(world: org.oncraft.ecs.EcsWorld): List<Pair<String, Int>> =
        world.stats().componentCounts.map { it.key to it.count }

    private fun simpleName(key: String): String = key.substringAfterLast('.').substringAfterLast('#')

    private fun defaultDbPath(worldId: PocketWorldId): Path =
        Paths.get(System.getProperty("user.dir"))
            .resolve("build")
            .resolve(".run")
            .resolve("pocket-worlds")
            .resolve("${worldId.value}.db")

    private fun parse(args: Array<String>): Options {
        var world = "alpha"
        var ticks = DEFAULT_TICKS
        var db: Path? = null
        var smoke = false
        var help = false
        var index = 0
        while (index < args.size) {
            when (val arg = args[index]) {
                "--world" -> {
                    world = requireValue(args, index, arg)
                    index += 2
                }
                "--ticks" -> {
                    val value = requireValue(args, index, arg)
                    ticks = value.toIntOrNull()
                        ?: throw IllegalArgumentException("--ticks must be an integer: $value")
                    index += 2
                }
                "--db" -> {
                    db = Paths.get(requireValue(args, index, arg))
                    index += 2
                }
                "--smoke" -> {
                    smoke = true
                    index += 1
                }
                "--help", "-h" -> {
                    help = true
                    index += 1
                }
                else -> throw IllegalArgumentException("Unknown argument: $arg")
            }
        }
        if (world.isBlank()) throw IllegalArgumentException("--world must not be blank")
        if (ticks < 0) throw IllegalArgumentException("--ticks must be non-negative: $ticks")
        if (ticks > MAX_TICKS) {
            throw IllegalArgumentException("--ticks must be at most $MAX_TICKS: $ticks")
        }
        return Options(world = world, ticks = ticks, db = db, smoke = smoke, help = help)
    }

    private fun requireValue(args: Array<String>, index: Int, option: String): String {
        if (index + 1 >= args.size) {
            throw IllegalArgumentException("$option requires a value")
        }
        return args[index + 1]
    }

    private fun usage(): String = buildString {
        append("usage: pocket-worlds --world <id> --ticks N [--db path] [--smoke]\n")
        append("  --world <id>   pocket world id (default: alpha)\n")
        append("  --ticks N      deterministic ticks to simulate (default: $DEFAULT_TICKS)\n")
        append("  --db path      SQLite file (default: build/.run/pocket-worlds/<id>.db)\n")
        append("  --smoke        run the reopen/round-trip smoke checks\n")
    }

    private data class Options(
        val world: String,
        val ticks: Int,
        val db: Path?,
        val smoke: Boolean,
        val help: Boolean = false,
    )

    private val CELLS = listOf(
        Triple(0L, 0L, 0),
        Triple(0L, 0L, 1),
        Triple(-1L, 2L, 0),
    )
}
