package org.oncraft.parser.qmm

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.quest.model.Quest
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * Parser for the .qmm (Quest Manager Modern) JSON format.
 *
 * The .qmm format wraps the quest in a document:
 * { "format": "qmm", "formatVersion": 1, "meta": {...}, "quest": {...} }
 *
 * Supports localization: if a location's text starts with "$", it is treated as
 * a key into meta.localization[language][key].
 */
object QmmParser {

    private val mapper: ObjectMapper = jacksonObjectMapper()

    /**
     * Parses a .qmm JSON string into a [Quest].
     *
     * @param json the JSON string to parse
     * @param language the language code for localization (default "en")
     */
    fun parseJson(json: String, language: String = "en"): Result<Quest> {
        return try {
            val rootNode: JsonNode = mapper.readTree(json)

            // Check format
            val format = rootNode["format"]?.asText()
            if (format != "qmm") {
                return Result.Failure(
                    OnCraftError.ParseError(
                        "Invalid format: expected 'qmm', got '${format ?: "null"}'"
                    )
                )
            }

            // Check formatVersion
            val formatVersion = rootNode["formatVersion"]?.asInt()
            if (formatVersion != 1) {
                return Result.Failure(
                    OnCraftError.ParseError(
                        "Unsupported formatVersion: $formatVersion (only 1 is supported)"
                    )
                )
            }

            // Extract quest node
            val questNode = rootNode["quest"]
                ?: return Result.Failure(
                    OnCraftError.ParseError("Missing 'quest' field in .qmm document")
                )

            // Apply localization if available
            val localizedQuest = applyLocalization(questNode, rootNode["meta"], language)

            // Deserialize directly to Quest (Quest has @JsonProperty annotations)
            val quest = mapper.treeToValue(localizedQuest, Quest::class.java)

            // Validate quest structure
            Quest.validate(quest)

            Result.Success(quest)
        } catch (e: IllegalArgumentException) {
            Result.Failure(OnCraftError.ParseError(e.message ?: "Unknown parse error", e))
        } catch (e: Exception) {
            Result.Failure(OnCraftError.ParseError("Failed to parse quest JSON: ${e.message}", e))
        }
    }

    /**
     * Parses a .qmm file from the given [path].
     */
    fun parseFile(path: Path, language: String = "en"): Result<Quest> {
        return try {
            val json = Files.readString(path)
            parseJson(json, language)
        } catch (e: IOException) {
            Result.Failure(
                OnCraftError.ParseError("Cannot read file: $path", e)
            )
        }
    }

    private fun applyLocalization(
        questNode: JsonNode,
        metaNode: JsonNode?,
        language: String
    ): JsonNode {
        if (metaNode == null || !metaNode.has("localization")) {
            return questNode
        }

        val localization = metaNode["localization"]
        if (!localization.isObject || localization.size() == 0) {
            return questNode
        }

        // Try the requested language, fall back to "en"
        val langNode = if (localization.has(language)) {
            localization[language]
        } else if (localization.has("en")) {
            localization["en"]
        } else {
            return questNode
        }

        if (!langNode.isObject) return questNode

        // Create a mutable copy of the quest node
        val modified = questNode.deepCopy() as ObjectNode

        // Apply localization to locations
        val locationsNode = modified.get("locations")
        if (locationsNode != null && locationsNode.isObject) {
            val locationsObj = locationsNode as ObjectNode
            val locationFieldNames = locationsObj.fieldNames().asSequence().toList()
            for (locationKey in locationFieldNames) {
                val locNode = locationsObj.get(locationKey) as? ObjectNode ?: continue

                // Localize location text
                val textField = locNode.get("text")
                val locationText = textField?.asText()
                if (locationText != null && locationText.startsWith("$")) {
                    val keyName = locationText.substring(1)
                    val localizedText = langNode.get(keyName)?.asText()
                    if (localizedText != null) {
                        locNode.put("text", localizedText)
                    }
                }

                // Localize transition texts
                val transitionsNode = locNode.get("transitions")
                if (transitionsNode != null && transitionsNode.isArray) {
                    for (i in 0 until transitionsNode.size()) {
                        val transition = transitionsNode[i] as? ObjectNode ?: continue
                        val transitionTextField = transition.get("text")
                        val transitionText = transitionTextField?.asText()
                        if (transitionText != null && transitionText.startsWith("$")) {
                            val keyName = transitionText.substring(1)
                            val localizedText = langNode.get(keyName)?.asText()
                            if (localizedText != null) {
                                transition.put("text", localizedText)
                            }
                        }
                    }
                }
            }
        }

        return modified
    }
}
