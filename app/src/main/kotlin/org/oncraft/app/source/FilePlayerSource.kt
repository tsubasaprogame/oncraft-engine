package org.oncraft.app.source

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.json.JsonMapper
import com.fasterxml.jackson.module.kotlin.kotlinModule
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.player.model.PlayerState
import org.oncraft.player.model.PlayerSource
import org.slf4j.LoggerFactory
import java.nio.file.Files
import java.nio.file.Path

/**
 * FilePlayerSource — реализация PlayerSource для загрузки/сохранения состояния игрока из JSON-файла.
 *
 * Обоснование: FilePlayerSource находится в :app, а не в :player-model,
 * потому что он зависит от Jackson (JSON-сериализация).
 * Тащить зависимости сериализации в :player-model нельзя — это нарушит принцип зависимости от абстракций.
 * :app — композиционный корень, где уместно собирать все зависимости.
 *
 * Формат файла: <saveDir>/player.json
 */
class FilePlayerSource(
    private val saveDir: Path
) : PlayerSource {

    private companion object {
        val log = LoggerFactory.getLogger(FilePlayerSource::class.java)
        val PLAYER_FILE_NAME = "player.json"

        val mapper: ObjectMapper = JsonMapper.builder()
            .addModule(kotlinModule())
            .build()
    }

    override val id: String = "file_player"

    private fun playerFilePath(): Path = saveDir.resolve(PLAYER_FILE_NAME)

    /**
     * Loads player state from player.json.
     * If the file does not exist or is invalid, returns a Failure with SourceError.
     */
    override suspend fun load(): Result<PlayerState> {
        val path = playerFilePath()

        if (!Files.exists(path)) {
            return Result.Failure(
                OnCraftError.SourceError("Player file not found: $path")
            )
        }

        return try {
            val state = mapper.readValue(path.toFile(), PlayerState.Active::class.java)
            Result.Success(state)
        } catch (e: Exception) {
            log.error("Failed to load player state from $path", e)
            Result.Failure(
                OnCraftError.SourceError("Failed to load player state: ${e.message}")
            )
        }
    }

    /**
     * Saves player state to player.json.
     * Creates the save directory if it does not exist.
     */
    override suspend fun save(state: PlayerState): Result<Unit> {
        val path = playerFilePath()

        return try {
            // Ensure parent directory exists
            Files.createDirectories(saveDir)

            mapper.writerWithDefaultPrettyPrinter().writeValue(path.toFile(), state)
            log.info("Player state saved to $path")
            Result.Success(Unit)
        } catch (e: Exception) {
            log.error("Failed to save player state to $path", e)
            Result.Failure(
                OnCraftError.SourceError("Failed to save player state: ${e.message}")
            )
        }
    }
}
