package org.oncraft.app.source

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.dialogue.model.Dialogue
import java.nio.file.Files
import java.nio.file.Path
import kotlin.streams.toList

/**
 * Загружает диалоги из директории.
 *
 * Формат: каждый .json файл — один Dialogue.
 */
class FileDialogueSource(
    private val baseDir: Path,
    private val mapper: ObjectMapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
) {
    fun load(): Result<List<Dialogue>> {
        if (!Files.exists(baseDir)) {
            return Result.Success(emptyList())
        }
        if (!Files.isDirectory(baseDir)) {
            return Result.Failure(
                OnCraftError.SourceError("Dialogues path is not a directory: $baseDir")
            )
        }
        return try {
            val results = Files.list(baseDir).use { stream ->
                stream
                    .filter { it.fileName.toString().endsWith(".json") }
                    .map { path -> loadOne(path) }
                    .toList()
            }
            val failureMessages = mutableListOf<String>()
            val successDialogues = mutableListOf<Dialogue>()
            for (r in results) {
                when (r) {
                    is Result.Success<*> -> successDialogues.add(r.value as Dialogue)
                    is Result.Failure -> failureMessages.add(r.error.message ?: "unknown")
                }
            }
            if (failureMessages.isNotEmpty()) {
                return Result.Failure(
                    OnCraftError.ParseError(
                        "Failed to load ${failureMessages.size} dialogue(s): " +
                        failureMessages.joinToString("; ")
                    )
                )
            }
            Result.Success(successDialogues)
        } catch (e: Exception) {
            Result.Failure(
                OnCraftError.SourceError("Dialogue load failed: ${e.message}", e)
            )
        }
    }

    private fun loadOne(path: Path): Result<Dialogue> {
        return try {
            val json = Files.readString(path, Charsets.UTF_8)
            val dialogue = mapper.readValue(json, Dialogue::class.java)
            Result.Success(dialogue)
        } catch (e: Exception) {
            Result.Failure(
                OnCraftError.ParseError(
                    "Failed to parse ${path.fileName}: ${e.message}", e
                )
            )
        }
    }
}
