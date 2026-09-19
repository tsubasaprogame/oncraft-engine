package org.oncraft.parser.qm

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.exc.MismatchedInputException
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.quest.model.Quest
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * Parser for the .qm (Quest Manager) JSON format.
 *
 * The .qm format has the Quest object at the JSON root:
 * { "id": "...", "title": "...", "startLocationId": "...", ... }
 */
object QmParser {

    private val mapper: ObjectMapper = jacksonObjectMapper()
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    /**
     * Parses a JSON string into a [Quest].
     */
    fun parseJson(json: String): Result<Quest> {
        return try {
            println("[QmParser] json.take(500): ${json.take(500)}")
            val quest: Quest = mapper.readValue(json, Quest::class.java)
            Quest.validate(quest)
            Result.Success(quest)
        } catch (e: MismatchedInputException) {
            Result.Failure(
                OnCraftError.ParseError(
                    "JSON structure mismatch: expected Quest object, got ${e.targetType?.simpleName ?: "null"}",
                    e
                )
            )
        } catch (e: IllegalArgumentException) {
            Result.Failure(OnCraftError.ParseError(e.message ?: "Unknown parse error", e))
        } catch (e: Exception) {
            Result.Failure(OnCraftError.ParseError("Failed to parse quest JSON: ${e.message}", e))
        }
    }

    /**
     * Parses a .qm file from the given [path].
     */
    fun parseFile(path: Path): Result<Quest> {
        return try {
            val json = Files.readString(path)
            parseJson(json)
        } catch (e: IOException) {
            Result.Failure(
                OnCraftError.ParseError("Cannot read file: $path", e)
            )
        }
    }
}
