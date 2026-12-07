package org.oncraft.asset.pipeline

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AssetManifestTest {

    @Test
    fun `manifest round-trips all fields through JSON`() {
        val texture = AssetEntry(
            id = "sprites/player",
            type = AssetType.TEXTURE,
            sourcePath = "sprites/player.png",
            importerId = "png",
            importerVersion = 1,
            sourceHash = "abc123",
            artifactPath = "abc123.png",
            dependencies = listOf("sprites/base", "palette"),
        )
        val data = AssetEntry(
            id = "tables/loot",
            type = AssetType.DATA,
            sourcePath = "tables/loot.json",
            importerId = "json",
            importerVersion = 3,
            sourceHash = "def456",
            artifactPath = "def456.json",
        )

        val json = AssetJson.toJson(AssetManifest(assets = listOf(texture, data)))
        val parsed = AssetJson.fromJson(json)

        assertEquals(AssetManifest.CURRENT_VERSION, parsed.version)
        assertEquals(listOf("sprites/player", "tables/loot"), parsed.assets.map { it.id })
        assertEquals(texture, parsed.find("sprites/player"))
        assertEquals(data, parsed.find("tables/loot"))
        assertTrue(json.contains("\"sourceHash\""))
        assertTrue(json.contains("\"dependencies\""))
    }

    @Test
    fun `entries are sorted by id for deterministic output`() {
        val manifest = AssetManifest(
            assets = listOf(
                AssetEntry(id = "b"),
                AssetEntry(id = "a"),
                AssetEntry(id = "c"),
            ),
        )

        val parsed = AssetJson.fromJson(AssetJson.toJson(manifest))

        assertEquals(listOf("a", "b", "c"), parsed.assets.map { it.id })
    }

    @Test
    fun `unknown fields and unknown type fall back to safe defaults`() {
        val parsed = AssetJson.fromJson(
            """
            {
              "version": 1,
              "assets": [
                {
                  "id": "only-id",
                  "type": "FUTURE_KIND",
                  "unknownField": "ignored"
                }
              ]
            }
            """.trimIndent(),
        )

        val entry = assertNotNull(parsed.find("only-id"))
        assertEquals(AssetType.UNKNOWN, entry.type)
        assertEquals(emptyList(), entry.dependencies)
        assertEquals(0, entry.importerVersion)
        assertEquals("", entry.sourceHash)
    }

    @Test
    fun `manifest defaults are empty and writable`(@TempDir dir: Path) {
        val path = dir.resolve("cooked/manifest.json")
        val empty = AssetManifest()

        assertTrue(AssetJson.writeIfChanged(path, empty))
        assertTrue(Files.isRegularFile(path))
        assertEquals(empty, AssetJson.readOrEmpty(path))

        Files.setLastModifiedTime(path, FileTime.fromMillis(1_000))
        assertFalse(AssetJson.writeIfChanged(path, empty))
        assertEquals(FileTime.fromMillis(1_000), Files.getLastModifiedTime(path))

        val changed = empty.upsert(AssetEntry(id = "new"))
        assertTrue(AssetJson.writeIfChanged(path, changed))
        assertEquals(changed, AssetJson.readOrEmpty(path))
    }

    @Test
    fun `upsert replaces by id and remove ignores missing id`() {
        val original = AssetManifest(assets = listOf(AssetEntry(id = "a", sourceHash = "1")))

        val updated = original
            .upsert(AssetEntry(id = "a", sourceHash = "2"))
            .upsert(AssetEntry(id = "b"))

        assertEquals(2, updated.assets.size)
        assertEquals("2", updated.find("a")?.sourceHash)
        assertEquals(setOf("a", "b"), updated.ids)

        val removed = updated.remove("a").remove("missing")
        assertEquals(setOf("b"), removed.ids)
    }
}
