package org.oncraft.save.model.migrations

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode
import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.save.model.GameSave
import org.oncraft.save.model.SaveMigration
import java.util.UUID

/**
 * Migration from save format v1 to v2.
 *
 * Change: PlayerState.inventory from Map<String, Int> to Inventory.
 * Old: { "iron": 5, "gold": 2 }
 * New: { "slots": { "<uuid>": { instanceId, templateId, count, ... } } }
 */
class V1ToV2Migration(
    private val mapper: ObjectMapper
) : SaveMigration {

    override val fromVersion: Int = 1
    override val toVersion: Int = 2

    @Suppress("UNCHECKED_CAST")
    private fun <T : JsonNode> ObjectNode.safeSet(field: String, value: T): T =
        this.set(field, value)

    override fun migrate(save: GameSave): Result<GameSave> {
        val playerNode = save.sections["player"]
            ?: return Result.Success(save.copy(formatVersion = 2))

        if (!playerNode.isObject) {
            return Result.Failure(
                OnCraftError.MigrationFailed(
                    "V1ToV2: player section is not an object"
                )
            )
        }

        val player: ObjectNode = playerNode as ObjectNode
        val inventoryNode = player.get("inventory")
            ?: return Result.Success(save.copy(formatVersion = 2))

        if (!inventoryNode.isObject) {
            return Result.Success(save.copy(formatVersion = 2))
        }

        val inv: ObjectNode = inventoryNode as ObjectNode

        // If already new format (has "slots") — skip
        if (inv.has("slots")) {
            return Result.Success(save.copy(formatVersion = 2))
        }

        // Convert map-style inventory to slots
        val newSlots: ObjectNode = mapper.createObjectNode()
        val fields = inv.fields()
        while (fields.hasNext()) {
            val field = fields.next()
            val templateId = field.key
            val countNode: JsonNode = field.value
            val count = countNode.asInt()
            if (count > 0) {
                val instanceId = UUID.randomUUID().toString()
                val itemNode: ObjectNode = mapper.createObjectNode().apply {
                    put("instanceId", instanceId)
                    put("templateId", templateId)
                    putNull("customName")
                    put("count", count)
                    val emptyStats: ObjectNode = mapper.createObjectNode()
                    safeSet("customStats", emptyStats)
                    putNull("durability")
                }
                newSlots.safeSet(instanceId, itemNode)
            }
        }

        val newInventory: ObjectNode = mapper.createObjectNode().apply {
            safeSet("slots", newSlots)
        }
        player.safeSet("inventory", newInventory)

        return Result.Success(save.copy(formatVersion = 2))
    }
}
