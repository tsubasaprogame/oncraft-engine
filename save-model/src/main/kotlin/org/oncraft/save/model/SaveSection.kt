package org.oncraft.save.model

/**
 * Одна секция save-файла.
 *
 * Реализуется снаружи (:app), не в :save-model. Движки не должны
 * знать про save-формат — адаптеры живут в :app.
 *
 * sectionId уникален в пределах save-файла.
 * serialize() возвращает data-класс или Map, который Jackson
 * превратит в JsonNode.
 */
interface SaveSection {
    val sectionId: String
    val sectionVersion: Int
    fun serialize(): Any
}
