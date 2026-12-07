package org.oncraft.asset.pipeline

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.awt.Color
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AssetPipelineTest {

    @Test
    fun `pipeline imports, caches and hot-reloads a changed png`(@TempDir dir: Path) {
        val sourceRoot = dir.resolve("source")
        val cookedRoot = dir.resolve("cooked")
        val png = sourceRoot.resolve("sprites/player.png")
        writePng(png, color = Color.RED.rgb)

        AssetPipeline(sourceRoot, cookedRoot).use { pipeline ->
            val initial = pipeline.importAll()
            assertTrue(initial.failures.isEmpty(), "failures: ${initial.failures}")
            val first = initial.outcomes.single()
            assertEquals(ImportStatus.IMPORTED, first.status)

            val cached = pipeline.importAll().outcomes.single()
            assertTrue(cached.cacheHit)
            assertEquals(first.entry, cached.entry)

            writePng(png, color = Color.GREEN.rgb, width = 8, height = 6)

            val reimported = assertNotNull(
                awaitValue {
                    val batch = pipeline.hotReload()
                    assertTrue(batch.failures.isEmpty(), "failures: ${batch.failures}")
                    batch.outcomes.firstOrNull { it.entry.sourceHash != first.entry.sourceHash }
                },
                "watcher did not deliver the changed png",
            )

            assertFalse(reimported.cacheHit)
            assertNotEquals(first.entry.artifactPath, reimported.entry.artifactPath)
            assertTrue(Files.isRegularFile(reimported.artifactFile))
            assertEquals(Sha256.hashFile(png), reimported.entry.sourceHash)

            // Новый pipeline с тем же cooked root читает манифест и попадает в кэш.
            AssetPipeline(sourceRoot, cookedRoot, watch = false).use { reopened ->
                val reopenedOutcome = reopened.importAll().outcomes.single()
                assertTrue(reopenedOutcome.cacheHit)
                assertEquals(reimported.entry, reopenedOutcome.entry)
            }
        }
    }

    @Test
    fun `pipeline removes deleted source from manifest`(@TempDir dir: Path) {
        val sourceRoot = dir.resolve("source")
        val cookedRoot = dir.resolve("cooked")
        val png = sourceRoot.resolve("textures/glow.png")
        writePng(png)

        AssetPipeline(sourceRoot, cookedRoot).use { pipeline ->
            assertEquals(1, pipeline.importAll().outcomes.size)

            Files.delete(png)

            var removedIds: List<String> = emptyList()
            val delivered = awaitCondition {
                val batch = pipeline.hotReload()
                removedIds = batch.removedIds
                batch.removedIds.isNotEmpty()
            }

            assertTrue(delivered, "watcher did not deliver the deleted png")
            assertEquals(listOf("textures/glow.png"), removedIds)
            assertEquals(null, pipeline.cache.manifest.find("textures/glow.png"))
            // Сам cooked-артефакт не удаляется: его может использовать текущая сессия.
            assertTrue(Files.list(cookedRoot).use { files -> files.anyMatch { it.toString().endsWith(".png") } })
        }
    }

    @Test
    fun `pipeline without watcher works for headless import`(@TempDir dir: Path) {
        val sourceRoot = dir.resolve("source")
        val cookedRoot = dir.resolve("cooked")
        writePng(sourceRoot.resolve("single.png"))

        AssetPipeline(sourceRoot, cookedRoot, watch = false).use { pipeline ->
            val outcome = pipeline.importAll().outcomes.single()

            assertEquals("single.png", outcome.entry.id)
            assertEquals(emptyList(), pipeline.pollChanges())
            assertTrue(pipeline.hotReload().isEmpty)
        }
    }
}
