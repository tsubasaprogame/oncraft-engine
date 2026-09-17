package org.oncraft.save.model.migrations

import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.save.model.GameSave
import org.oncraft.save.model.SaveMigration
import java.util.UUID

/**
 * Миграция save v2 -> v3.
 *
 * Изменение: PlayerState.shipId: String -> PlayerState.ship: ShipInstance?
 *
 * Старый формат: "shipId": "starter_ship"
 * Новый формат:  "ship": {
 *     "id": "<uuid>",
 *     "templateId": "starter_ship",
 *     "name": "starter_ship",
 *     "hullHp": 100, "maxHullHp": 100,
 *     "shieldHp": 50, "maxShieldHp": 50,
 *     "fuel": 20.0, "maxFuel": 20.0,
 *     "cargoCapacity": 10, "speed": 5,
 *     "stats": {}
 * }
 *
 * ВАЖНО: это "сырой" ShipInstance без резолва из ShipTemplate.
 * Когда :app загрузит save, ShipResolver сможет подтянуть реальные
 * значения из TemplateRegistry. Пока — конвертируем как есть.
 */
class V2ToV3Migration(
    private val mapper: ObjectMapper
) : SaveMigration {

    override val fromVersion: Int = 2
    override val toVersion: Int = 3

    override fun migrate(save: GameSave): Result<GameSave> {
        val playerNode = save.sections["player"]
            ?: return Result.Success(save.copy(formatVersion = 3))

        if (!playerNode.isObject) {
            return Result.Failure(
                OnCraftError.MigrationFailed("V2ToV3: player section is not an object")
            )
        }

        val player = playerNode as ObjectNode

        // Если уже есть "ship" — уже мигрирован, просто убираем shipId если остался
        if (player.has("ship")) {
            player.remove("shipId")
            return Result.Success(save.copy(formatVersion = 3))
        }

        val shipIdNode = player.get("shipId")
        if (shipIdNode == null || shipIdNode.isNull) {
            // Нет корабня — просто удаляем поле shipId
            player.remove("shipId")
            return Result.Success(save.copy(formatVersion = 3))
        }

        val shipId = shipIdNode.asText()
        val shipNode = mapper.createObjectNode().apply {
            put("id", UUID.randomUUID().toString())
            put("templateId", shipId)
            put("name", shipId)
            put("hullHp", 100)
            put("maxHullHp", 100)
            put("shieldHp", 50)
            put("maxShieldHp", 50)
            put("fuel", 20.0)
            put("maxFuel", 20.0)
            put("cargoCapacity", 10)
            put("speed", 5)
            set<ObjectNode>("stats", mapper.createObjectNode())
        }

        player.remove("shipId")
        player.set<ObjectNode>("ship", shipNode)

        return Result.Success(save.copy(formatVersion = 3))
    }
}
