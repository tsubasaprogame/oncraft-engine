package org.oncraft.save.model

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.oncraft.core.errors.Result
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GameSaveCompatibilityTest {

    private fun readResource(name: String): ByteArray =
        requireNotNull(javaClass.getResourceAsStream("/compat/save/$name")) {
            "Missing test resource /compat/save/$name"
        }.use { it.readBytes() }

    private fun copyFixture(dir: Path, name: String, slot: String = "slot1"): Path {
        val path = dir.resolve("$slot.json")
        Files.write(path, readResource(name))
        return path
    }

    @Test
    fun `save v1 fixture loads with metadata and unknown opaque section preserved`(@TempDir dir: Path) {
        val path = copyFixture(dir, "fixture_save_v1_with_unknown_section.json")
        val before = Files.readAllBytes(path)

        val service = GameSaveService(dir, SaveRegistry(), { "Test" })
        val loaded = (service.load("slot1") as Result.Success).value

        assertEquals(1, loaded.formatVersion)
        assertEquals("2026-01-02T03:04:05Z", loaded.savedAt)
        assertEquals("Ranger", loaded.playerName)
        assertEquals("Ranger", loaded.metadata.playerName)
        assertEquals("0.5.0", loaded.metadata.gameVersion)
        assertEquals(1234L, loaded.metadata.playtimeSeconds)
        assertEquals("Prologue", loaded.metadata.questTitle)
        assertEquals("Sector-7", loaded.metadata.location)
        assertEquals(0L, loaded.metadata.fileSizeBytes)

        val player = loaded.sections["player"]!!
        assertEquals(9001L, player.get("credits").asLong())
        assertEquals(3L, player.get("level").asLong())
        assertEquals(10L, player.get("nested").get("hp").asLong())
        assertEquals("core", player.get("nested").get("name").asText())

        val unknown = loaded.sections["unknown_mod"]!!
        assertTrue(unknown.get("futureFlag").asBoolean())
        assertEquals(7L, unknown.get("payload").get("value").asLong())
        assertEquals(listOf(1L, 2L, 3L), unknown.get("payload").get("list").map { it.asLong() })

        // Load must not mutate fixture bytes.
        assertTrue(before.contentEquals(Files.readAllBytes(path)))

        // Explicit migrator with no steps (currentVersion 1) accepts v1.
        val migrated = SaveMigrator(emptyList(), currentVersion = SaveFormat.CURRENT_VERSION).migrate(loaded)
        assertTrue(migrated is Result.Success)
        assertEquals(1, (migrated as Result.Success).value.formatVersion)
    }

    @Test
    fun `future save is rejected by explicit migrator and bad shape fails without mutation`(@TempDir dir: Path) {
        copyFixture(dir, "fixture_save_v2_future.json", "future")
        val before = Files.readAllBytes(dir.resolve("future.json"))

        val migrator = SaveMigrator(emptyList(), currentVersion = SaveFormat.CURRENT_VERSION)
        val service = GameSaveService(dir, SaveRegistry(), { "Test" }, migrator)

        val result = service.load("future")
        assertTrue(result is Result.Failure)
        val msg = (result as Result.Failure).error.message ?: ""
        assertTrue(msg.contains("future version"), msg)
        assertTrue(before.contentEquals(Files.readAllBytes(dir.resolve("future.json"))))
        // Document the existing permissive default; consumers requiring strict load must provide a migrator.
        val permissive = GameSaveService(dir, SaveRegistry(), { "Test" }).load("future")
        assertTrue(permissive is Result.Success)
        assertEquals(2, (permissive as Result.Success).value.formatVersion)

        // Bad shape: parse failure, original bytes unchanged.
        copyFixture(dir, "fixture_save_bad_shape.json", "bad")
        val badBefore = Files.readAllBytes(dir.resolve("bad.json"))
        val bad = GameSaveService(dir, SaveRegistry(), { "Test" }).load("bad")
        assertTrue(bad is Result.Failure)
        assertTrue(badBefore.contentEquals(Files.readAllBytes(dir.resolve("bad.json"))))
    }

    @Test
    fun `saving through real service produces loadable v1 file and keeps no tmp`(@TempDir dir: Path) {
        // Exercise actual save path (production API) without mutating fixture inputs.
        val registry = SaveRegistry()
        val service = GameSaveService(dir, registry, { "Ranger" })
        val saved = service.save("roundtrip")
        assertTrue(saved is Result.Success)
        val path = (saved as Result.Success).value
        assertTrue(Files.exists(path))
        assertFalse(Files.exists(dir.resolve("roundtrip.json.tmp")))

        val loaded = (service.load("roundtrip") as Result.Success).value
        assertEquals(SaveFormat.CURRENT_VERSION, loaded.formatVersion)
        assertEquals("Ranger", loaded.playerName)
    }

    @Test
    fun `immutable compatibility fixtures match pinned SHA256`() {
        val pinned = mapOf(
            "fixture_save_bad_shape.json" to "5273e180b3a8d60076d7b79e73b8960c0f0f94f8dbf4dcc5e4b18bdd047006c2",
            "fixture_save_v1_with_unknown_section.json" to "baf2a27af658f4b684b4aad247dfc728ce19acfaf91512f9851e48d0f53a2aee",
            "fixture_save_v2_future.json" to "e7ccc277a6affdf507d644ba1290fd314d78e1714650a9d4ba421bb64bc4b948",
        )
        for ((name, hash) in pinned) {
            val bytes = requireNotNull(javaClass.getResourceAsStream("/compat/save/$name")).use { it.readBytes() }
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 0xff) }
            assertEquals(hash, digest, name)
        }
    }
}
