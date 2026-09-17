package org.oncraft.save.model

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result

/**
 * Applies migrations sequentially: v1->v2->v3->...->CURRENT.
 *
 * If a migration step is missing — Failure with a clear message.
 * If save.version > CURRENT — Failure "save from future version".
 */
class SaveMigrator(
    private val migrations: List<SaveMigration>,
    private val currentVersion: Int = SaveFormat.CURRENT_VERSION
) {

    fun migrate(save: GameSave): Result<GameSave> {
        var current = save
        while (current.formatVersion < currentVersion) {
            val next = migrations.find { it.fromVersion == current.formatVersion }
                ?: return Result.Failure(
                    OnCraftError.SaveError(
                        "No migration from version ${current.formatVersion} " +
                        "to ${current.formatVersion + 1}"
                    )
                )
            when (val result = next.migrate(current)) {
                is Result.Success -> current = result.value
                is Result.Failure -> return result
            }
        }
        if (current.formatVersion > currentVersion) {
            return Result.Failure(
                OnCraftError.SaveError(
                    "Save is from future version: ${current.formatVersion} " +
                    "(current: $currentVersion)"
                )
            )
        }
        return Result.Success(current)
    }
}
