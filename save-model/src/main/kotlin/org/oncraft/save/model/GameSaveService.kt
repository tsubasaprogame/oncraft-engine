package org.oncraft.save.model

import com.fasterxml.jackson.core.JsonParser
import com.fasterxml.jackson.core.JsonToken
import com.fasterxml.jackson.databind.DeserializationContext
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonDeserializer
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.SerializationFeature
import com.fasterxml.jackson.databind.module.SimpleModule
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Instant
import kotlin.io.path.nameWithoutExtension
import kotlin.streams.toList

/**
 * Custom module that normalizes Double values with no fractional part to Long.
 *
 * Jackson serializes Kotlin Long as JSON number. When deserializing into Any
 * (e.g. Map<String, Any>), Jackson defaults to Double for all numbers.
 * This module ensures that values like 9.0 are converted back to 9L,
 * while preserving actual doubles like 9.5.
 *
 * This only affects Any-typed fields, not typed fields like PlayerState.credits: Long.
 */
class DoubleToLongModule : SimpleModule() {
    init {
        addDeserializer(Any::class.java, object : JsonDeserializer<Any>() {
            override fun deserialize(p: JsonParser, ctxt: DeserializationContext): Any {
                return when (p.currentToken) {
                    JsonToken.VALUE_NUMBER_INT -> p.longValue
                    JsonToken.VALUE_NUMBER_FLOAT -> {
                        val d = p.doubleValue
                        if (d % 1.0 == 0.0) d.toLong() else d
                    }
                    JsonToken.VALUE_TRUE, JsonToken.VALUE_FALSE -> p.booleanValue
                    JsonToken.VALUE_STRING -> p.text
                    JsonToken.VALUE_NULL -> ""
                    else -> p.text
                }
            }
        })
    }
}

/**
 * Сервис сохранения/загрузки игры.
 *
 * Знает про SaveRegistry, но не знает, какие именно секции зарегистрированы.
 * Это позволяет добавлять новые секции без переписывания сервиса.
 */
class GameSaveService(
    private val saveDir: Path,
    private val registry: SaveRegistry,
    private val playerNameProvider: () -> String = { "Ranger" },
    private val migrator: SaveMigrator? = null
) {

    private val mapper: ObjectMapper = ObjectMapper()
        .registerModule(com.fasterxml.jackson.module.kotlin.KotlinModule.Builder().build())
        .registerModule(DoubleToLongModule())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
        .enable(SerializationFeature.INDENT_OUTPUT)

    fun save(slot: String): Result<Path> {
        require(slot.isNotBlank()) { "slot must not be blank" }
        Files.createDirectories(saveDir)
        val path = saveDir.resolve("$slot.json")
        val tmpPath = saveDir.resolve("$slot.json.tmp")
        return try {
            val playerName = playerNameProvider()
            val metadata = SaveMetadata(playerName = playerName)
            val save = GameSave(
                formatVersion = SaveFormat.CURRENT_VERSION,
                savedAt = Instant.now().toString(),
                playerName = playerName,
                metadata = metadata,
                sections = registry.buildSectionsJson(mapper)
            )
            val json = mapper.writeValueAsString(save)
            Files.writeString(tmpPath, json, Charsets.UTF_8)
            try {
                Files.move(
                    tmpPath,
                    path,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
                )
            } catch (e: AtomicMoveNotSupportedException) {
                // FAT32/exFAT/network drives may not support ATOMIC_MOVE.
                // Fall back to regular move with REPLACE_EXISTING.
                Files.move(tmpPath, path, StandardCopyOption.REPLACE_EXISTING)
            }
            Result.Success(path)
        } catch (e: Exception) {
            try { Files.deleteIfExists(tmpPath) } catch (_: Exception) {}
            Result.Failure(
                OnCraftError.SourceError("Save failed: ${e.message}", e)
            )
        }
    }

    fun load(slot: String): Result<GameSave> {
        require(slot.isNotBlank()) { "slot must not be blank" }
        val path = saveDir.resolve("$slot.json")
        if (!Files.exists(path)) {
            return Result.Failure(
                OnCraftError.SourceError("Save not found: $slot")
            )
        }
        return try {
            val json = Files.readString(path, Charsets.UTF_8)
            val save = mapper.readValue(json, GameSave::class.java)
            val migrated = migrator?.migrate(save) ?: Result.Success(save)
            when (migrated) {
                is Result.Success -> Result.Success(migrated.value)
                is Result.Failure -> migrated
            }
        } catch (e: Exception) {
            Result.Failure(
                OnCraftError.ParseError("Load failed: ${e.message}", e)
            )
        }
    }

    fun listSaves(): List<String> {
        if (!Files.exists(saveDir)) return emptyList()
        return Files.list(saveDir).use { stream ->
            stream
                .filter { it.fileName.toString().endsWith(".json") }
                .filter { it.fileName.toString() != "player.json" }
                .map { it.nameWithoutExtension }
                .toList()
        }
    }

    fun exists(slot: String): Boolean =
        Files.exists(saveDir.resolve("$slot.json"))

    /**
     * Fast reading metadata for all slots.
     * Does not load sections - only metadata.
     */
    fun listSavesWithInfo(): List<SaveSlotInfo> {
        if (!Files.exists(saveDir)) return emptyList()
        return try {
            Files.list(saveDir).use { stream ->
                stream
                    .filter { it.fileName.toString().endsWith(".json") }
                    .filter { it.fileName.toString() != "player.json" }
                    .map { path -> readSlotInfo(path) }
                    .filter { it != null }
                    .map { it!! }
                    .toList()
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun readSlotInfo(path: Path): SaveSlotInfo? {
        return try {
            val json = Files.readString(path, Charsets.UTF_8)
            val save = mapper.readValue(json, GameSave::class.java)
            SaveSlotInfo(
                slot = path.fileName.toString().removeSuffix(".json"),
                metadata = save.metadata,
                savedAt = save.savedAt,
                formatVersion = save.formatVersion
            )
        } catch (e: Exception) {
            null
        }
    }
}
