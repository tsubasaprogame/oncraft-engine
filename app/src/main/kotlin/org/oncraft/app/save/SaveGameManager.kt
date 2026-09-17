package org.oncraft.app.save

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.quest.model.ActiveQuestState
import org.oncraft.quest.model.CompletedQuestState
import org.oncraft.quest.model.FailedQuestState
import org.oncraft.quest.model.Quest
import org.oncraft.quest.model.QuestState
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant

/**
 * SaveGameManager — управление сохранениями квестов.
 *
 * @deprecated Will be removed after Step 6b (full migration to GameSaveService).
 */
@Deprecated("Will be removed after 6b")
class SaveGameManager(private val saveDir: Path) {

    init {
        Files.createDirectories(saveDir)
    }

    private val mapper: ObjectMapper = jacksonObjectMapper()
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    /**
     * Saves the current quest state to a slot file.
     */
    fun save(state: QuestState, quest: Quest, slotName: String): Result<Path> {
        val stateType = getStateType(state)
        val stateData = serializeState(state)
        val saveGame = SaveGame(
            stateType = stateType,
            state = stateData,
            questId = quest.id,
            quest = quest,
            savedAt = Instant.now().toString()
        )
        val file = saveDir.resolve("$slotName.json")
        val json = mapper.writeValueAsString(saveGame)
        Files.writeString(file, json)
        return Result.Success(file)
    }

    /**
     * Loads a save game from a slot file.
     */
    fun load(slotName: String): Result<SaveGame> {
        val file = saveDir.resolve("$slotName.json")
        if (!Files.exists(file)) {
            return Result.Failure(
                OnCraftError.SourceError("Save not found: $slotName")
            )
        }
        try {
            val json = Files.readString(file)
            val saveGame: SaveGame = mapper.readValue(json)
            val state = deserializeState(saveGame.stateType, saveGame.state)
            return Result.Success(SaveGame(
                stateType = saveGame.stateType,
                state = saveGame.state,
                questId = saveGame.questId,
                quest = saveGame.quest,
                savedAt = saveGame.savedAt
            ))
        } catch (e: Exception) {
            return Result.Failure(
                OnCraftError.SourceError("Failed to load save '$slotName': ${e.message}", e)
            )
        }
    }

    /**
     * Lists all save slot names (without .json extension).
     */
    fun listSaves(): List<String> {
        return if (Files.exists(saveDir)) {
            Files.list(saveDir)
                .filter { it.fileName.toString().endsWith(".json") }
                .map { it.fileName.toString().removeSuffix(".json") }
                .sorted()
                .toList()
        } else {
            emptyList()
        }
    }

    // --- State serialization/deserialization ---

    fun getStateType(state: QuestState): String = when (state) {
        is ActiveQuestState -> "Active"
        is CompletedQuestState -> "Completed"
        is FailedQuestState -> "Failed"
        else -> throw IllegalArgumentException("Unknown QuestState type: ${state::class}")
    }

    fun serializeState(state: QuestState): Map<String, Any> = when (state) {
        is ActiveQuestState -> mapOf(
            "questId" to state.questId,
            "currentLocationId" to state.currentLocationId,
            "parameters" to state.parameters,
            "visitedLocationIds" to state.visitedLocationIds.toList()
        )
        is CompletedQuestState -> mapOf(
            "questId" to state.questId,
            "currentLocationId" to state.currentLocationId,
            "parameters" to state.parameters,
            "visitedLocationIds" to state.visitedLocationIds.toList()
        )
        is FailedQuestState -> mapOf(
            "questId" to state.questId,
            "currentLocationId" to state.currentLocationId,
            "parameters" to state.parameters,
            "visitedLocationIds" to state.visitedLocationIds.toList(),
            "reason" to state.reason
        )
        else -> throw IllegalArgumentException("Unknown QuestState type: ${state::class}")
    }

    fun deserializeState(type: String, data: Map<String, Any>): QuestState {
        val questId = data["questId"] as String
        val currentLocationId = data["currentLocationId"] as String
        val rawParams = data["parameters"] as? Map<*, *> ?: emptyMap<Any, Any>()
        val parameters = rawParams.mapValues { (_, value) -> deserializeValue(value) }.mapKeys { it.key.toString() }
        val visitedLocationIds = (data["visitedLocationIds"] as? List<*>)?.map { it.toString() }?.toSet() ?: emptySet()

        return when (type) {
            "Active" -> ActiveQuestState(questId, currentLocationId, parameters, visitedLocationIds)
            "Completed" -> CompletedQuestState(questId, currentLocationId, parameters, visitedLocationIds)
            "Failed" -> {
                val reason = data["reason"] as? String ?: ""
                FailedQuestState(questId, currentLocationId, parameters, visitedLocationIds, reason)
            }
            else -> throw IllegalArgumentException("Unknown QuestState type: $type")
        }
    }

    private fun deserializeValue(value: Any?): Any = when (value) {
        is Number -> {
            val doubleValue = value.toDouble()
            if (doubleValue % 1.0 == 0.0) doubleValue.toLong() else doubleValue
        }
        is Boolean -> value
        is String -> value
        else -> ""
    }
}

/**
 * Data class for save game serialization.
 * Uses Map for state to avoid Jackson issues with sealed interfaces.
 */
data class SaveGame(
    val stateType: String,
    val state: Map<String, Any>,
    val questId: String,
    val quest: Quest,
    val savedAt: String
)
