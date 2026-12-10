package org.oncraft.app.save

import org.junit.jupiter.api.io.TempDir
import org.oncraft.core.errors.Result
import org.oncraft.save.model.GameSaveService
import org.oncraft.save.model.SaveRegistry
import org.oncraft.save.model.SaveSection
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GameSaveServiceTest {

    private class FakeSection(
        override val sectionId: String,
        private val payload: Any
    ) : SaveSection {
        override val sectionVersion: Int = 1
        override fun serialize(): Any = payload
    }

    private fun serviceWith(
        @TempDir tempDir: Path,
        vararg sections: SaveSection
    ): GameSaveService {
        val registry = SaveRegistry()
        sections.forEach { registry.register(it) }
        return GameSaveService(tempDir, registry, playerNameProvider = { "TestRanger" })
    }

    @Test
    fun `save creates file and load restores it`(@TempDir tempDir: Path) {
        val service = serviceWith(
            tempDir,
            FakeSection("player", mapOf("credits" to 1000L, "name" to "Ranger")),
            FakeSection("quest", mapOf("questId" to "example"))
        )

        val saveResult = service.save("slot1")
        assertTrue(saveResult is Result.Success)

        val path = (saveResult as Result.Success).value
        assertTrue(Files.exists(path))

        val loadResult = service.load("slot1")
        assertTrue(loadResult is Result.Success)

        val save = (loadResult as Result.Success).value
        assertEquals("TestRanger", save.playerName)
        assertEquals(2, save.sections.size)
        assertEquals(1000L, save.sections["player"]!!.get("credits").asLong())
        assertEquals("example", save.sections["quest"]!!.get("questId").asText())
    }

    @Test
    fun `load missing slot returns Failure`(@TempDir tempDir: Path) {
        val service = serviceWith(tempDir)
        val result = service.load("nope")
        assertTrue(result is Result.Failure)
    }

    @Test
    fun `listSaves returns only slots with json files`(@TempDir tempDir: Path) {
        val service = serviceWith(tempDir, FakeSection("player", mapOf("credits" to 1L)))
        service.save("alpha")
        service.save("beta")
        Files.writeString(tempDir.resolve("garbage.txt"), "not a save")

        val slots = service.listSaves().sorted()
        assertEquals(listOf("alpha", "beta"), slots)
    }

    @Test
    fun `exists works correctly`(@TempDir tempDir: Path) {
        val service = serviceWith(tempDir, FakeSection("player", mapOf("x" to 1L)))
        assertFalse(service.exists("missing"))
        service.save("real")
        assertTrue(service.exists("real"))
    }

    @Test
    fun `unknown sections in loaded save are preserved`(@TempDir tempDir: Path) {
        // Симулируем save из будущей версии
        val json = """
        {
          "formatVersion": 1,
          "savedAt": "2026-09-16T00:00:00Z",
          "playerName": "FutureRanger",
          "sections": {
            "player": { "credits": 500 },
            "combat": { "enemyHp": 42 },
            "shipVoice": { "voiceId": "pirate" }
          }
        }
        """.trimIndent()
        Files.writeString(tempDir.resolve("future.json"), json, Charsets.UTF_8)

        val service = serviceWith(tempDir)
        val result = service.load("future")
        assertTrue(result is Result.Success)

        val save = (result as Result.Success).value
        assertEquals(3, save.sections.size)
        assertTrue(save.sections.containsKey("combat"))
        assertTrue(save.sections.containsKey("shipVoice"))
    }
}
