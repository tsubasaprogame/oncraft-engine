package org.oncraft.scene.prefab

import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.scene.model.SceneAssetIndex
import org.oncraft.scene.model.SceneJson
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * Loads, validates and saves [ScenePrefab] files.
 *
 * Uses the same Jackson conventions as [SceneJson]: unknown fields are
 * ignored, nulls are omitted, map entries are sorted and output is indented.
 * Array order is normalized by [ScenePrefab.canonical], not by Jackson.
 */
class ScenePrefabService(
    private val mapper: ObjectMapper = SceneJson.mapper,
    private val migrator: PrefabMigrator = PrefabMigrator(),
) {

    /** Serialize a canonical prefab to stable UTF-8 JSON text. */
    fun encode(prefab: ScenePrefab): String =
        mapper.writeValueAsString(prefab.canonical())

    /**
     * Parse, migrate and validate a prefab document.
     *
     * @param assets optional asset lookup for dangling-reference checks
     */
    fun decode(json: String, assets: SceneAssetIndex? = null): Result<ScenePrefab> {
        return try {
            val tree = mapper.readTree(json)
                ?: return Result.Failure(OnCraftError.ParseError("Prefab JSON is empty"))
            if (!tree.isObject) {
                return Result.Failure(
                    OnCraftError.ParseError("Prefab JSON root must be an object"),
                )
            }
            val migrated = when (val result = migrator.migrate(tree as ObjectNode)) {
                is Result.Success -> result.value
                is Result.Failure -> return result
            }
            val prefab = mapper.treeToValue(migrated, ScenePrefab::class.java).canonical()
            val validation = PrefabValidator.validate(prefab, assets)
            if (!validation.valid) {
                return Result.Failure(
                    OnCraftError.ValidationError(
                        "Prefab document is invalid: " +
                            validation.issues.joinToString("; "),
                    ),
                )
            }
            Result.Success(prefab)
        } catch (e: JsonProcessingException) {
            Result.Failure(OnCraftError.ParseError("Prefab parse failed: ${e.message}", e))
        } catch (e: Exception) {
            Result.Failure(OnCraftError.ParseError("Prefab load failed: ${e.message}", e))
        }
    }

    fun load(path: Path, assets: SceneAssetIndex? = null): Result<ScenePrefab> {
        if (!Files.exists(path)) {
            return Result.Failure(OnCraftError.SourceError("Prefab not found: $path"))
        }
        return try {
            decode(Files.readString(path, Charsets.UTF_8), assets)
        } catch (e: Exception) {
            Result.Failure(OnCraftError.SourceError("Prefab read failed: ${e.message}", e))
        }
    }

    /**
     * Validate and atomically write [prefab] to [path].
     *
     * Mirrors `SceneDocumentService.save`: invalid input fails before any file
     * is created, writes go through a temporary sibling and the temporary file
     * is removed on failure.
     */
    fun save(
        path: Path,
        prefab: ScenePrefab,
        assets: SceneAssetIndex? = null,
    ): Result<Path> {
        if (prefab.version > ScenePrefabFormat.CURRENT_VERSION) {
            return Result.Failure(
                OnCraftError.ValidationError(
                    "Prefab is from future version: ${prefab.version} " +
                        "(current: ${ScenePrefabFormat.CURRENT_VERSION})",
                ),
            )
        }
        val canonical = prefab.copy(version = ScenePrefabFormat.CURRENT_VERSION).canonical()
        val validation = PrefabValidator.validate(canonical, assets)
        if (!validation.valid) {
            return Result.Failure(
                OnCraftError.ValidationError(
                    "Prefab document is invalid: " +
                        validation.issues.joinToString("; "),
                ),
            )
        }

        val parent = path.toAbsolutePath().parent
        val tmp = path.resolveSibling(path.fileName.toString() + ".tmp")
        return try {
            if (parent != null) Files.createDirectories(parent)
            Files.writeString(tmp, encode(canonical), Charsets.UTF_8)
            try {
                Files.move(
                    tmp,
                    path,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (e: AtomicMoveNotSupportedException) {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING)
            }
            Result.Success(path)
        } catch (e: Exception) {
            try {
                Files.deleteIfExists(tmp)
            } catch (_: Exception) {
                // Best effort cleanup; the original failure is more useful.
            }
            Result.Failure(OnCraftError.SourceError("Prefab save failed: ${e.message}", e))
        }
    }
}
