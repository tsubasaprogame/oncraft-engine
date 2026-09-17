package org.oncraft.save.model

import org.oncraft.core.errors.Result

/**
 * One migration step between two save format versions.
 * Example: v1 -> v2 (when integrating Inventory).
 */
interface SaveMigration {
    val fromVersion: Int
    val toVersion: Int
    fun migrate(save: GameSave): Result<GameSave>
}
