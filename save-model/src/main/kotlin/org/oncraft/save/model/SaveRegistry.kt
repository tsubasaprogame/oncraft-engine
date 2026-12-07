package org.oncraft.save.model

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper

/**
 * Реестр секций. Кто регистрируется — тот и попадает в save-файл.
 *
 * Registry НЕ хранит состояние. Он только знает, какие секции
 * существуют и как их сериализовать.
 */
class SaveRegistry {

    private val sections = mutableMapOf<String, SaveSection>()

    fun register(section: SaveSection) {
        require(section.sectionId.isNotBlank()) {
            "sectionId must not be blank"
        }
        sections[section.sectionId] = section
    }

    fun registered(): Map<String, SaveSection> = sections.toMap()

    fun has(sectionId: String): Boolean = sections.containsKey(sectionId)

    /**
     * Прогоняет все зарегистрированные секции через Jackson.
     * Возвращает Map<String, JsonNode>, готовый для записи в GameSave.
     */
    fun buildSectionsJson(mapper: ObjectMapper): Map<String, JsonNode> {
        return sections.mapValues { (_, section) ->
            mapper.valueToTree(section.serialize())
        }
    }
}
