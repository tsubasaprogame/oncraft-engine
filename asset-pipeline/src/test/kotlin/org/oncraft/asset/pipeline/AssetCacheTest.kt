package org.oncraft.asset.pipeline

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.awt.Color
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import kotlin.io.path.createDirectories
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AssetCacheTest {

    @Test
    fun `second import is a cache hit and does not rewrite the artifact`(@TempDir dir: Path) {
        val sourceRoot = dir.resolve("source")
        val cookedRoot = dir.resolve("cooked")
        val png = sourceRoot.resolve("sprites/player.png")
        writePng(png)

        val cache = AssetCache(sourceRoot, cookedRoot)
        val first = cache.importAsset(png)

        assertEquals(ImportStatus.IMPORTED, first.status)
        assertFalse(first.cacheHit)
        assertTrue(first.artifactWritten)
        assertTrue(Files.isRegularFile(first.artifactFile))
        assertTrue(Files.isRegularFile(cache.manifestFile))

        Files.setLastModifiedTime(first.artifactFile, FileTime.fromMillis(1_600_000_000_000))
        val second = cache.importAsset(png)

        assertTrue(second.cacheHit)
        assertFalse(second.artifactWritten)
        assertEquals(first.entry, second.entry)
        assertEquals(first.artifactFile, second.artifactFile)
        assertEquals(
            FileTime.fromMillis(1_600_000_000_000),
            Files.getLastModifiedTime(second.artifactFile),
        )
        assertEquals(first.entry, assertNotNull(cache.manifest.find("sprites/player.png")))
    }

    @Test
    fun `changed source is reimported to a new content-addressed artifact`(@TempDir dir: Path) {
        val sourceRoot = dir.resolve("source")
        val cookedRoot = dir.resolve("cooked")
        val png = sourceRoot.resolve("sprites/player.png")
        writePng(png, color = Color.RED.rgb)

        val cache = AssetCache(sourceRoot, cookedRoot)
        val first = cache.importAsset(png)
        val oldHash = first.entry.sourceHash
        val oldArtifact = first.artifactFile

        writePng(png, color = Color.BLUE.rgb, width = 6)
        val second = cache.importAsset(png)
        val newHash = Sha256.hashFile(png)

        assertFalse(second.cacheHit)
        assertEquals(ImportStatus.IMPORTED, second.status)
        assertNotEquals(oldHash, second.entry.sourceHash)
        assertEquals(newHash, second.entry.sourceHash)
        assertEquals("$newHash.png", second.entry.artifactPath)
        assertEquals(cookedRoot.toAbsolutePath().resolve("$newHash.png"), second.artifactFile)
        assertNotEquals(first.entry.artifactPath, second.entry.artifactPath)
        assertTrue(Files.isRegularFile(oldArtifact), "old artifact stays available until GC")
        assertTrue(Files.isRegularFile(second.artifactFile))
        assertEquals(newHash, Sha256.hashFile(second.artifactFile))

        // Новый экземпляр кэша видит актуальный манифест и попадает в кэш.
        val reloaded = AssetCache(sourceRoot, cookedRoot)
        val third = reloaded.importAsset(png)
        assertTrue(third.cacheHit)
        assertEquals(newHash, third.entry.sourceHash)
    }

    @Test
    fun `importer version change invalidates the cache`(@TempDir dir: Path) {
        val sourceRoot = dir.resolve("source")
        val cookedRoot = dir.resolve("cooked")
        val png = sourceRoot.resolve("sprites/player.png")
        writePng(png)

        val first = AssetCache(sourceRoot, cookedRoot).importAsset(png)
        Files.setLastModifiedTime(first.artifactFile, FileTime.fromMillis(1_600_000_000_000))
        val sameVersion = AssetCache(sourceRoot, cookedRoot).importAsset(png)
        assertTrue(sameVersion.cacheHit)
        assertEquals(
            FileTime.fromMillis(1_600_000_000_000),
            Files.getLastModifiedTime(sameVersion.artifactFile),
        )

        val bumped = AssetCache(
            sourceRoot = sourceRoot,
            cookedRoot = cookedRoot,
            importers = listOf(PngImporter(version = PngImporter.CURRENT_VERSION + 1)),
        )
        val reimported = bumped.importAsset(png)

        assertFalse(reimported.cacheHit)
        assertEquals(ImportStatus.IMPORTED, reimported.status)
        assertTrue(reimported.artifactWritten)
        assertEquals(PngImporter.CURRENT_VERSION + 1, reimported.entry.importerVersion)
        assertEquals(first.entry.artifactPath, reimported.entry.artifactPath)
        assertEquals(first.entry.sourceHash, reimported.entry.sourceHash)
        assertNotEquals(
            FileTime.fromMillis(1_600_000_000_000),
            Files.getLastModifiedTime(reimported.artifactFile),
        )
        assertEquals(
            PngImporter.CURRENT_VERSION + 1,
            assertNotNull(bumped.manifest.find("sprites/player.png")).importerVersion,
        )
    }

    @Test
    fun `missing artifact forces importer to run again`(@TempDir dir: Path) {
        val sourceRoot = dir.resolve("source")
        val cookedRoot = dir.resolve("cooked")
        val png = sourceRoot.resolve("sprites/player.png")
        writePng(png)

        val cache = AssetCache(sourceRoot, cookedRoot)
        val first = cache.importAsset(png)
        Files.delete(first.artifactFile)

        val second = cache.importAsset(png)

        assertFalse(second.cacheHit)
        assertTrue(second.artifactWritten)
        assertTrue(Files.isRegularFile(second.artifactFile))
    }

    @Test
    fun `importAll reports corrupt png without aborting other assets`(@TempDir dir: Path) {
        val sourceRoot = dir.resolve("source")
        val cookedRoot = dir.resolve("cooked")
        writePng(sourceRoot.resolve("good.png"))
        sourceRoot.resolve("broken.png").apply {
            parent.createDirectories()
            Files.writeString(this, "not a png")
        }

        val batch = AssetCache(sourceRoot, cookedRoot).importAll()

        assertEquals(listOf("good.png"), batch.outcomes.map { it.entry.sourcePath })
        assertEquals(1, batch.failures.size)
        assertEquals("broken.png", batch.failures.single().sourcePath)
        assertTrue(batch.failures.single().message.contains("broken.png"))
    }

    @Test
    fun `importAll is deterministic and idempotent`(@TempDir dir: Path) {
        val sourceRoot = dir.resolve("source")
        val cookedRoot = dir.resolve("cooked")
        writePng(sourceRoot.resolve("z/last.png"))
        writePng(sourceRoot.resolve("a/first.png"))

        val cache = AssetCache(sourceRoot, cookedRoot)
        val first = cache.importAll()
        val manifestAfterFirst = Files.readString(cache.manifestFile)
        val second = cache.importAll()

        assertEquals(listOf("a/first.png", "z/last.png"), first.outcomes.map { it.entry.sourcePath })
        assertTrue(first.outcomes.none { it.cacheHit })
        assertTrue(second.outcomes.all { it.cacheHit })
        assertEquals(manifestAfterFirst, Files.readString(cache.manifestFile))
        assertEquals(first.outcomes.map { it.entry }, second.outcomes.map { it.entry })
    }
}
