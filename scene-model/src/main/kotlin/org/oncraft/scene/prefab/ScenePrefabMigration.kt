package org.oncraft.scene.prefab

import com.fasterxml.jackson.databind.node.ObjectNode
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result

/**
 * One prefab-format migration step.
 *
 * Like scene migrations, prefab migrations operate on raw JSON before typed
 * deserialization. v1 is the first prefab format, so production registries are
 * empty for now.
 */
class PrefabMigration(
    val fromVersion: Int,
    val transform: (ObjectNode) -> ObjectNode,
)

/**
 * Applies [PrefabMigration] steps sequentially (vN -> vN+1 -> current).
 *
 * A newer file is rejected instead of being guessed at; a missing step is an
 * explicit failure. Prefab versions are independent from scene and save
 * versions.
 */
class PrefabMigrator(
    private val migrations: List<PrefabMigration> = emptyList(),
    private val currentVersion: Int = ScenePrefabFormat.CURRENT_VERSION,
) {
    fun migrate(root: ObjectNode): Result<ObjectNode> {
        val versionNode = root.get("version")
        val version = when {
            versionNode == null || versionNode.isNull -> ScenePrefabFormat.CURRENT_VERSION
            !versionNode.isIntegralNumber -> return Result.Failure(
                OnCraftError.ParseError("Prefab version must be an integer"),
            )

            else -> versionNode.asInt()
        }

        if (version > currentVersion) {
            return Result.Failure(
                OnCraftError.ValidationError(
                    "Prefab is from future version: $version (current: $currentVersion)",
                ),
            )
        }
        if (version < 0) {
            return Result.Failure(
                OnCraftError.ValidationError("Prefab version must not be negative: $version"),
            )
        }

        var current: ObjectNode = root.deepCopy()
        var cursor = version
        while (cursor < currentVersion) {
            val migration = migrations.firstOrNull { it.fromVersion == cursor }
                ?: return Result.Failure(
                    OnCraftError.ValidationError(
                        "No prefab migration from version $cursor to ${cursor + 1}",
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
