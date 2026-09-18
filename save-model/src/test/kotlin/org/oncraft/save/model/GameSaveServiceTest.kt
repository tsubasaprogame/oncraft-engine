package org.oncraft.save.model

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import org.oncraft.core.errors.Result
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path

class GameSaveServiceTest {

    private fun serviceWith(
        tempDir: Path,
        vararg sections: SaveSection
    ): GameSaveService {
        val registry = SaveRegistry().apply {
            sections.forEach { register(it) }
        }
        return GameSaveService(tempDir, registry, { "Test" })
    }

    private data class FakeSectionData(
        val credits: Long
    )

    private class FakeSection(
        private val id: String,
        private val data: Map<String, Any>
    ) : SaveSection {
        override val sectionId: String = id
        override val sectionVersion: Int = 1
        override fun serialize(): Any = FakeSectionData(data["credits"] as Long)
    }

    @Test
    fun `save does not leave tmp file`() {
        val tempDir = Files.createTempDirectory("save-test")
        try {
            val service = serviceWith(
                tempDir,
                FakeSection("player", mapOf("credits" to 1L))
            )
            service.save("slot1")
            val tmpFiles = Files.list(tempDir).use { stream ->
                stream.filter { it.fileName.toString().endsWith(".tmp") }.toList()
            }
            assertTrue(tmpFiles.isEmpty(), "No .tmp files should remain")
        } finally {
            Files.walk(tempDir)
                .sorted(Comparator.reverseOrder())
                .forEach { f ->
                    try { Files.delete(f) } catch (_: Exception) {}
                }
        }
    }

    @Test
    fun `save overwrites existing atomically`() {
        val tempDir = Files.createTempDirectory("save-test")
        try {
            val registry1 = SaveRegistry().apply {
                register(FakeSection("player", mapOf("credits" to 100L)))
            }
            val service1 = GameSaveService(tempDir, registry1, { "Test" })
            service1.save("slot1")

            val registry2 = SaveRegistry().apply {
                register(FakeSection("player", mapOf("credits" to 200L)))
            }
            val service2 = GameSaveService(tempDir, registry2, { "Test" })
            service2.save("slot1")

            val loaded = service2.load("slot1") as Result.Success
            val mapper = ObjectMapper()
            val credits: Long = loaded.value.sections["player"]!!.get("credits").asLong()
            assertEquals(200L, credits)
        } finally {
            Files.walk(tempDir)
                .sorted(Comparator.reverseOrder())
                .forEach { f ->
                    try { Files.delete(f) } catch (_: Exception) {}
                }
        }
    }

    @Test
    fun `save creates file`() {
        val tempDir = Files.createTempDirectory("save-test")
        try {
            val service = serviceWith(
                tempDir,
                FakeSection("player", mapOf("credits" to 50L))
            )
            val result = service.save("mysave")
            assertTrue(result is Result.Success)
            assertTrue(Files.exists(tempDir.resolve("mysave.json")))
        } finally {
            Files.walk(tempDir)
                .sorted(Comparator.reverseOrder())
                .forEach { f ->
                    try { Files.delete(f) } catch (_: Exception) {}
                }
        }
    }

    @Test
    fun `load returns Success for existing slot`() {
        val tempDir = Files.createTempDirectory("save-test")
        try {
            val service = serviceWith(
                tempDir,
                FakeSection("player", mapOf("credits" to 42L))
            )
            service.save("slot1")
            val result = service.load("slot1")
            assertTrue(result is Result.Success)
        } finally {
            Files.walk(tempDir)
                .sorted(Comparator.reverseOrder())
                .forEach { f ->
                    try { Files.delete(f) } catch (_: Exception) {}
                }
        }
    }

    @Test
    fun `load returns Failure for missing slot`() {
        val tempDir = Files.createTempDirectory("save-test")
        try {
            val service = GameSaveService(tempDir, SaveRegistry(), { "Test" })
            val result = service.load("nonexistent")
            assertTrue(result is Result.Failure)
        } finally {
            Files.delete(tempDir)
        }
    }

    @Test
    fun `listSaves returns saved slot names`() {
        val tempDir = Files.createTempDirectory("save-test")
        try {
            val service = serviceWith(
                tempDir,
                FakeSection("player", mapOf("credits" to 1L))
            )
            service.save("save1")
            service.save("save2")
            val saves = service.listSaves()
            assertEquals(2, saves.size)
            assertTrue(saves.contains("save1"))
            assertTrue(saves.contains("save2"))
        } finally {
            Files.walk(tempDir)
                .sorted(Comparator.reverseOrder())
                .forEach { f ->
                    try { Files.delete(f) } catch (_: Exception) {}
                }
        }
    }

    @Test
    fun `exists returns true for saved slot`() {
        val tempDir = Files.createTempDirectory("save-test")
        try {
            val service = serviceWith(
                tempDir,
                FakeSection("player", mapOf("credits" to 1L))
            )
            service.save("slot1")
            assertTrue(service.exists("slot1"))
        } finally {
            Files.walk(tempDir)
                .sorted(Comparator.reverseOrder())
                .forEach { f ->
                    try { Files.delete(f) } catch (_: Exception) {}
                }
        }
    }

    @Test
    fun `exists returns false for unsaved slot`() {
        val tempDir = Files.createTempDirectory("save-test")
        try {
            val service = GameSaveService(tempDir, SaveRegistry(), { "Test" })
            assertFalse(service.exists("slot1"))
        } finally {
            Files.delete(tempDir)
        }
    }

    @Test
    fun `save blank slot throws IllegalArgumentException`() {
        val tempDir = Files.createTempDirectory("save-test")
        try {
            val service = GameSaveService(tempDir, SaveRegistry(), { "Test" })
            assertThrows(IllegalArgumentException::class.java) {
                service.save("")
            }
            assertThrows(IllegalArgumentException::class.java) {
                service.save("   ")
            }
        } finally {
            Files.delete(tempDir)
        }
    }

    @Test
    fun `load blank slot throws IllegalArgumentException`() {
        val tempDir = Files.createTempDirectory("save-test")
        try {
            val service = GameSaveService(tempDir, SaveRegistry(), { "Test" })
            assertThrows(IllegalArgumentException::class.java) {
                service.load("")
            }
        } finally {
            Files.delete(tempDir)
        }
    }

    @Test
    fun `load without migrator works as before`() {
        val tempDir = Files.createTempDirectory("save-test")
        try {
            val service = serviceWith(
                tempDir,
                FakeSection("player", mapOf("credits" to 42L))
            )
            service.save("slot1")
            val result = service.load("slot1")
            assertTrue(result is Result.Success)
        } finally {
            Files.walk(tempDir)
                .sorted(Comparator.reverseOrder())
                .forEach { f ->
                    try { Files.delete(f) } catch (_: Exception) {}
                }
        }
    }

    @Test
    fun `load with migrator and save version equals currentVersion`() {
        val tempDir = Files.createTempDirectory("save-test")
        try {
            val migrator = SaveMigrator(emptyList(), currentVersion = 1)
            val service = GameSaveService(
                tempDir,
                SaveRegistry(),
                { "Test" },
                migrator
            )
            val save = GameSave(
                formatVersion = 1,
                savedAt = "",
                playerName = "Test",
                sections = emptyMap()
            )
            val path = tempDir.resolve("slot1.json")
            val json = ObjectMapper()
                .registerModule(com.fasterxml.jackson.module.kotlin.KotlinModule.Builder().build())
                .writeValueAsString(save)
            java.nio.file.Files.writeString(path, json, Charsets.UTF_8)

            val result = service.load("slot1")
            assertTrue(result is Result.Success)
        } finally {
            Files.walk(tempDir)
                .sorted(Comparator.reverseOrder())
                .forEach { f ->
                    try { Files.delete(f) } catch (_: Exception) {}
                }
        }
    }

    @Test
    fun `listSavesWithInfo returns slot info`() {
        val tempDir = Files.createTempDirectory("save-test")
        try {
            val registry = SaveRegistry().apply {
                register(FakeSection("player", mapOf("credits" to 1000L)))
            }
            val service = GameSaveService(tempDir, registry, { "Ranger" })

            service.save("slot1")
            service.save("slot2")

            val infos = service.listSavesWithInfo()
            assertEquals(2, infos.size)
            
            // Debug: check what's in the JSON
            val json1 = Files.readString(tempDir.resolve("slot1.json"), Charsets.UTF_8)
            val testMapper = ObjectMapper()
                .registerModule(com.fasterxml.jackson.module.kotlin.KotlinModule.Builder().build())
                .configure(com.fasterxml.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
            val loadedGameSave = testMapper.readValue(json1, GameSave::class.java)
            assertEquals("Ranger", loadedGameSave.metadata.playerName, "metadata from direct load")
            
            assertEquals("Ranger", infos[0].metadata.playerName)
            assertEquals(4, infos[0].formatVersion)
        } finally {
            Files.walk(tempDir)
                .sorted(Comparator.reverseOrder())
                .forEach { f ->
                    try { Files.delete(f) } catch (_: Exception) {}
                }
        }
    }

    @Test
    fun `listSavesWithInfo ignores player json`() {
        val tempDir = Files.createTempDirectory("save-test")
        try {
            Files.writeString(
                tempDir.resolve("player.json"),
                """{"type":"active","playerId":"p1","name":"R"}"""
            )
            val service = GameSaveService(tempDir, SaveRegistry(), { "Ranger" })

            val infos = service.listSavesWithInfo()
            assertTrue(infos.isEmpty())
        } finally {
            Files.walk(tempDir)
                .sorted(Comparator.reverseOrder())
                .forEach { f ->
                    try { Files.delete(f) } catch (_: Exception) {}
                }
        }
    }
}
