package org.oncraft.asset.pipeline

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import kotlin.io.path.createDirectories
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PngImporterTest {

    private val importer = PngImporter()

    @Test
    fun `valid png is copied to content-addressed artifact without resizing`(@TempDir dir: Path) {
        val source = dir.resolve("source/player.png")
        val cooked = dir.resolve("cooked")
        writePng(source, width = 7, height = 5)
        val hash = Sha256.hashFile(source)

        val artifact = importer.import(
            ImportRequest(
                assetId = "player",
                source = source,
                sourceHash = hash,
                cookedDir = cooked,
            ),
        )

        assertEquals(cooked.toAbsolutePath().resolve("$hash.png"), artifact.path)
        assertEquals(AssetType.TEXTURE, artifact.type)
        assertEquals(7, artifact.width)
        assertEquals(5, artifact.height)
        assertTrue(artifact.written)
        assertTrue(Files.isRegularFile(artifact.path))
        assertEquals(Files.size(source), artifact.sizeBytes)
        assertEquals(hash, Sha256.hashFile(artifact.path))

        val image = ImageIO.read(artifact.path.toFile())
        assertEquals(7, image.width)
        assertEquals(5, image.height)
    }

    @Test
    fun `import is idempotent and keeps the content-addressed path`(@TempDir dir: Path) {
        val source = dir.resolve("source/player.png")
        val cooked = dir.resolve("cooked")
        writePng(source)
        val hash = Sha256.hashFile(source)
        val first = importer.import(ImportRequest("player", source, hash, cooked))
        val second = importer.import(ImportRequest("player", source, hash, cooked))

        assertEquals(first.path, second.path)
        assertEquals(hash, Sha256.hashFile(second.path))
        assertEquals(Files.size(source), second.sizeBytes)
    }

    @Test
    fun `corrupt png reports an error`(@TempDir dir: Path) {
        val source = dir.resolve("broken.png")
        source.parent.createDirectories()
        Files.writeString(source, "this is definitely not a png")

        val error = assertFailsWith<AssetImportException> {
            importer.import(
                ImportRequest(
                    assetId = "broken",
                    source = source,
                    sourceHash = Sha256.hashFile(source),
                    cookedDir = dir.resolve("cooked"),
                ),
            )
        }

        assertTrue(error.message!!.contains("broken.png"), error.message)
        assertFalse(Files.exists(dir.resolve("cooked").resolve("${Sha256.hashFile(source)}.png")))
    }

    @Test
    fun `non-png extension is not supported`(@TempDir dir: Path) {
        val file = dir.resolve("texture.jpg")

        assertFalse(importer.supports(file))
        assertTrue(importer.supports(dir.resolve("TEXTURE.PNG")))
    }
}
