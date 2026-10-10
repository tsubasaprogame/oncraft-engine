package org.oncraft.world.model

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.registerKotlinModule

/**
 * Фасад для сериализации/десериализации NpcState в JsonNode.
 * Используется для работы с PersistentInstance.overrides.
 * TD-78 Step 1.
 */
object NpcOverrides {
    private val mapper = ObjectMapper().apply {
        registerKotlinModule()
        configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
    }

    /**
     * Парсит NpcState из JsonNode.
     * Возвращает дефолтное состояние при null или ошибке парсинга.
     * Fail-safe: никогда не бросает исключение.
     */
    fun parse(node: JsonNode?): NpcState {
        if (node == null) return NpcState()
        return try {
            mapper.treeToValue(node, NpcState::class.java) ?: NpcState()
        } catch (e: Exception) {
            NpcState()  // fallback on any parse error
        }
    }

    /**
     * Сериализует NpcState в JsonNode.
     */
    fun serialize(state: NpcState): JsonNode {
        return mapper.valueToTree(state)
    }
}
