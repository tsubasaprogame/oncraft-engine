package org.oncraft.save.model.migrations

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ArrayNode
import com.fasterxml.jackson.databind.node.ObjectNode
import org.oncraft.core.errors.Result
import org.oncraft.save.model.GameSave
import org.oncraft.save.model.SaveMigration

/**
 * Миграция save v3 -> v4.
 *
 * Изменение: PlayerState.Active получил поле missionLog: MissionLog.
 * Старые save (v3) не содержат missionLog — добавляем пустой.
 *
 * Idempotent: если missionLog уже есть — не трогает.
 */
class V3ToV4Migration(
    private val mapper: ObjectMapper
) : SaveMigration {

    override val fromVersion: Int = 3
    override val toVersion: Int = 4

    override fun migrate(save: GameSave): Result<GameSave> {
        val playerNode = save.sections["player"]
            ?: return Result.Success(save.copy(formatVersion = 4))

        if (!playerNode.isObject) {
            return Result.Success(save.copy(formatVersion = 4))
        }

        val player = playerNode as ObjectNode

        if (!player.has("missionLog")) {
            val emptyMissionLog = mapper.createObjectNode().apply {
                set<ArrayNode>("active", mapper.createArrayNode())
                set<ArrayNode>("completed", mapper.createArrayNode())
                set<ArrayNode>("failed", mapper.createArrayNode())
            }
            player.set<ObjectNode>("missionLog", emptyMissionLog)
        }

        return Result.Success(save.copy(formatVersion = 4))
    }
}
