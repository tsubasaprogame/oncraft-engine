package org.oncraft.save.model

import org.oncraft.core.errors.Result
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class SaveMigratorTest {

    private class FakeMigration(
        override val fromVersion: Int,
        override val toVersion: Int,
        val transform: (GameSave) -> GameSave
    ) : SaveMigration {
        override fun migrate(save: GameSave): Result<GameSave> =
            Result.Success(transform(save))
    }

    private class FailingMigration(
        override val fromVersion: Int,
        override val toVersion: Int
    ) : SaveMigration {
        override fun migrate(save: GameSave): Result<GameSave> =
            Result.Failure(
                org.oncraft.core.errors.OnCraftError.SaveError("Migration failed")
            )
    }

    @Test
    fun `migrate save with version == current returns unchanged`() {
        val migrator = SaveMigrator(emptyList(), currentVersion = 1)
        val save = GameSave(formatVersion = 1, savedAt = "", playerName = "Test")
        val result = migrator.migrate(save)
        assertTrue(result is Result.Success)
        assertEquals(1, (result as Result.Success).value.formatVersion)
    }

    @Test
    fun `migrate save with version less than current applies migration`() {
        val migration = FakeMigration(1, 2) { save ->
            save.copy(formatVersion = 2, playerName = "Migrated")
        }
        val migrator = SaveMigrator(listOf(migration), currentVersion = 2)
        val save = GameSave(formatVersion = 1, savedAt = "", playerName = "Old")
        val result = migrator.migrate(save) as Result.Success
        assertEquals(2, result.value.formatVersion)
        assertEquals("Migrated", result.value.playerName)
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

    @Test
    fun `chain migration v1 to v2 to v3`() {
        val m1 = FakeMigration(1, 2) { save -> save.copy(formatVersion = 2) }
        val m2 = FakeMigration(2, 3) { save -> save.copy(formatVersion = 3, playerName = "v3") }
        val migrator = SaveMigrator(listOf(m1, m2), currentVersion = 3)
        val save = GameSave(formatVersion = 1, savedAt = "", playerName = "v1")
        val result = migrator.migrate(save) as Result.Success
        assertEquals(3, result.value.formatVersion)
        assertEquals("v3", result.value.playerName)
    }

    @Test
    fun `migration failure returns Failure`() {
        val migrator = SaveMigrator(
            listOf(FailingMigration(1, 2)),
            currentVersion = 2
        )
        val save = GameSave(formatVersion = 1, savedAt = "", playerName = "Test")
        val result = migrator.migrate(save)
        assertTrue(result is Result.Failure)
    }
}
