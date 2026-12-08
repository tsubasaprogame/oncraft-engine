package org.oncraft.scene.model

import com.fasterxml.jackson.annotation.JsonInclude
import com.fasterxml.jackson.core.JsonProcessingException
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** Shared Jackson configuration for scene documents. */
object SceneJson {
    /**
     * Safe defaults:
     * - unknown fields are ignored (additive evolution);
     * - map entries are sorted by key (deterministic output);
     * - nulls are omitted;
     * - output is indented for review-friendly diffs.
     *
     * Array order is *not* normalized by Jackson; [SceneDocument.canonical]
     * handles entities and component order.
     */
    val mapper: ObjectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
        .setSerializationInclusion(JsonInclude.Include.NON_NULL)
        .enable(SerializationFeature.INDENT_OUTPUT)
        .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
}

/**
 * Loads and saves [SceneDocument] files.
 *
 * Writes go through `\<name>.tmp` and `ATOMIC_MOVE + REPLACE_EXISTING`, with the
 * same `REPLACE_EXISTING` fallback used by `GameSaveService` for file systems
 * without atomic moves. The temporary file is removed on failure.
 */
class SceneDocumentService(
    private val mapper: ObjectMapper = SceneJson.mapper,
    private val migrator: SceneMigrator = SceneMigrator(),
) {

    /** Serialize a canonical document to stable UTF-8 JSON text. */
    fun encode(document: SceneDocument): String =
        mapper.writeValueAsString(document.canonical())

    /**
     * Parse, migrate and validate a scene document.
     *
     * @param assets optional asset lookup for dangling-reference checks
     */
    fun decode(json: String, assets: SceneAssetIndex? = null): Result<SceneDocument> {
        return try {
            val tree = mapper.readTree(json)
                ?: return Result.Failure(OnCraftError.ParseError("Scene JSON is empty"))
            if (!tree.isObject) {
                return Result.Failure(OnCraftError.ParseError("Scene JSON root must be an object"))
            }
            val migrated = when (val result = migrator.migrate(tree as ObjectNode)) {
                is Result.Success -> result.value
                is Result.Failure -> return result
            }
            val document = mapper.treeToValue(migrated, SceneDocument::class.java).canonical()
            val validation = SceneValidator.validate(document, assets)
            if (!validation.valid) {
                return Result.Failure(
                    OnCraftError.ValidationError(
                        "Scene document is invalid: " +
                            validation.issues.joinToString("; "),
                    ),
                )
            }
            Result.Success(document)
        } catch (e: JsonProcessingException) {
            Result.Failure(OnCraftError.ParseError("Scene parse failed: ${e.message}", e))
        } catch (e: Exception) {
            Result.Failure(OnCraftError.ParseError("Scene load failed: ${e.message}", e))
        }
    }

    fun load(path: Path, assets: SceneAssetIndex? = null): Result<SceneDocument> {
        if (!Files.exists(path)) {
            return Result.Failure(OnCraftError.SourceError("Scene not found: $path"))
        }
        return try {
            decode(Files.readString(path, Charsets.UTF_8), assets)
        } catch (e: Exception) {
            Result.Failure(OnCraftError.SourceError("Scene read failed: ${e.message}", e))
        }
    }

    /**
     * Validate and atomically write [document] to [path].
     *
     * The target file is never left half-written: invalid documents fail before
     * the temporary file is created.
     */
    fun save(
        path: Path,
        document: SceneDocument,
        assets: SceneAssetIndex? = null,
    ): Result<Path> {
        if (document.version > SceneFormat.CURRENT_VERSION) {
            return Result.Failure(
                OnCraftError.ValidationError(
                    "Scene is from future version: ${document.version} " +
                        "(current: ${SceneFormat.CURRENT_VERSION})",
                ),
            )
        }
        val canonical = document.copy(version = SceneFormat.CURRENT_VERSION).canonical()
        val validation = SceneValidator.validate(canonical, assets)
        if (!validation.valid) {
            return Result.Failure(
                OnCraftError.ValidationError(
                    "Scene document is invalid: " +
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
            Result.Failure(OnCraftError.SourceError("Scene save failed: ${e.message}", e))
        }
    }
}
