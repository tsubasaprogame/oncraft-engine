package org.oncraft.asset.pipeline

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AssetWatcherTest {

    @Test
    fun `watcher reports a file created in the temp dir`(@TempDir root: Path) {
        AssetWatcher(root).use { watcher ->
            val file = root.resolve("new.png")
            Files.write(file, byteArrayOf(1, 2, 3))

            val changes = awaitChanges(watcher)

            assertTrue(
                changes.any { it.fileName.toString() == "new.png" },
                "Expected new.png in $changes",
            )
        }
    }

    @Test
    fun `watcher reports modification in a nested directory`(@TempDir root: Path) {
        val nested = root.resolve("sprites/ships")
        nested.createDirectories()
        val file = nested.resolve("player.png")
        Files.write(file, byteArrayOf(1))

        AssetWatcher(root).use { watcher ->
            Files.write(file, byteArrayOf(2, 3, 4))

            val changes = awaitChanges(watcher)

            assertTrue(
                changes.any { it.fileName.toString() == "player.png" },
                "Expected player.png in $changes",
            )
        }
    }

    @Test
    fun `poll is non-blocking and empty without changes`(@TempDir root: Path) {
        AssetWatcher(root).use { watcher ->
            val started = System.nanoTime()
            val changes = watcher.poll()
            val elapsedMillis = (System.nanoTime() - started) / 1_000_000

            assertEquals(emptyList(), changes)
            assertTrue(elapsedMillis < 1_000, "poll blocked for $elapsedMillis ms")
        }
    }

    @Test
    fun `close is idempotent and stops delivery`(@TempDir root: Path) {
        val watcher = AssetWatcher(root)
        watcher.close()
        watcher.close()

        assertEquals(emptyList(), watcher.poll())
    }
}
