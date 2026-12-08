package org.oncraft.scene.model

import com.fasterxml.jackson.databind.node.ObjectNode
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result

/**
 * One scene-format migration step.
 *
 * Migrations operate on the raw JSON object so they can rename or reshape
 * fields before the current data classes are deserialized. Registering a
 * migration is an explicit act: there are no production migrations yet because
 * v1 is the first format.
 */
class SceneMigration(
    val fromVersion: Int,
    val transform: (ObjectNode) -> ObjectNode,
)

/**
 * Applies [SceneMigration] steps sequentially: vN -> vN+1 -> ... -> current.
 *
 * A newer file is rejected instead of being guessed at. A missing step is also
 * an explicit failure: silently accepting an older layout would hide data loss.
 */
class SceneMigrator(
    private val migrations: List<SceneMigration> = emptyList(),
    private val currentVersion: Int = SceneFormat.CURRENT_VERSION,
) {
    fun migrate(root: ObjectNode): Result<ObjectNode> {
        val versionNode = root.get("version")
        val version = when {
            versionNode == null || versionNode.isNull -> SceneFormat.CURRENT_VERSION
            !versionNode.isIntegralNumber -> return Result.Failure(
                OnCraftError.ParseError("Scene version must be an integer"),
            )
            else -> versionNode.asInt()
        }

        if (version > currentVersion) {
            return Result.Failure(
                OnCraftError.ValidationError(
                    "Scene is from future version: $version (current: $currentVersion)",
                ),
            )
        }
        if (version < 0) {
            return Result.Failure(
                OnCraftError.ValidationError("Scene version must not be negative: $version"),
            )
        }

        var current: ObjectNode = root.deepCopy()
        var cursor = version
        while (cursor < currentVersion) {
            val migration = migrations.firstOrNull { it.fromVersion == cursor }
                ?: return Result.Failure(
                    OnCraftError.ValidationError(
                        "No scene migration from version $cursor to ${cursor + 1}",
                    ),
                )
            current = migration.transform(current)
            cursor += 1
            current.put("version", cursor)
        }

        if (version != currentVersion) {
            current.put("version", currentVersion)
        }
        return Result.Success(current)
    }
}
