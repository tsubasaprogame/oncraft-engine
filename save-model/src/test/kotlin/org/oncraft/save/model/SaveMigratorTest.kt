package org.oncraft.save.model

import org.oncraft.core.errors.Result
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class SaveMigratorTest {

    @Test
    fun `migrate save with version == current returns unchanged`() {
        val migrator = SaveMigrator(emptyList(), currentVersion = 1)
        val save = GameSave(formatVersion = 1, savedAt = "", playerName = "Test")
        val result = migrator.migrate(save)
        assertTrue(result is Result.Success)
        assertEquals(1, (result as Result.Success).value.formatVersion)
    }

    @Test
    fun `migrate save with no migration available returns Failure`() {
        val migrator = SaveMigrator(emptyList(), currentVersion = 2)
        val save = GameSave(formatVersion = 1, savedAt = "", playerName = "Test")
        val result = migrator.migrate(save)
        assertTrue(result is Result.Failure)
    }

    @Test
    fun `migrate save with version greater than current returns Failure`() {
        val migrator = SaveMigrator(emptyList(), currentVersion = 1)
        val save = GameSave(formatVersion = 2, savedAt = "", playerName = "Future")
        val result = migrator.migrate(save)
        assertTrue(result is Result.Failure)
    }
}
