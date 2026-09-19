package org.oncraft.app.source

import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.module.kotlin.KotlinModule
import org.oncraft.quest.model.QuestMeta
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.isRegularFile

class FileQuestIndexSource(
    private val baseDir: Path
) {
    private val mapper = ObjectMapper()
        .registerModule(KotlinModule.Builder().build())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)

    fun scan(language: String = "en"): List<QuestMeta> {
        if (!Files.exists(baseDir)) return emptyList()
        return Files.walk(baseDir, 1)
            .filter { it.isRegularFile() && (it.extension == "qm" || it.extension == "qmm") }
            .map { file: Path ->
                try {
                    val json = Files.readString(file)
                    val raw = mapper.readTree(json)
                    // Normalize: .qmm wraps quest in { "quest": {...} }
                    val tree = when (raw.get("format")?.asText()) {
                        "qmm" -> raw.get("quest") ?: raw
                        else -> raw
                    }
                    val id = tree.get("id")?.asText()
                    if (id == null) {
                        System.err.println("[QuestIndex] no id in $file")
                        return@map null
                    }
                    val triggersNode = tree.get("triggers")
                    val parsedTriggers: List<org.oncraft.quest.model.QuestTrigger> =
                        if (triggersNode != null && triggersNode.isArray) {
                            triggersNode.mapNotNull { node ->
                                try {
                                    mapper.treeToValue(node, org.oncraft.quest.model.QuestTrigger::class.java)
                                } catch (e: Exception) {
                                    System.err.println("[QuestIndex] failed to parse trigger in $file: ${e.message}")
                                    null
                                }
                            }
                        } else {
                            emptyList()
                        }
                    val finalTriggers = if (parsedTriggers.isEmpty())
                        listOf(org.oncraft.quest.model.QuestTrigger.Manual)
                    else parsedTriggers

                    QuestMeta(
                        id = id,
                        fileName = file.fileName.toString(),
                        title = resolveTitle(tree, raw, id, language),
                        factionId = tree.get("factionId")?.asText(),
                        version = tree.get("version")?.asText() ?: "1.0",
                        triggers = finalTriggers
                    )
                } catch (e: Exception) {
                    System.err.println("[QuestIndex] failed $file: ${e.message}")
                    null
                }
            }
            .filter { it != null }
            .map { it!! }
            .toList()
            .sortedBy { it.title }
    }

    /**
     * Если title = "$key", ищем в meta.localization[lang][key].
     * Fallback: requested → en → ru → id.
     */
    private fun resolveTitle(
        questNode: com.fasterxml.jackson.databind.JsonNode,
        rawRoot: com.fasterxml.jackson.databind.JsonNode,
        fallbackId: String,
        language: String
    ): String {
        val rawTitle = questNode.get("title")?.asText() ?: return fallbackId
        if (!rawTitle.startsWith("$")) return rawTitle

        val key = rawTitle.substring(1)
        val meta = rawRoot.get("meta") ?: return fallbackId
        val loc = meta.get("localization") ?: return fallbackId

        // Try requested language → en → ru
        val langs = listOf(language, "en", "ru").distinct()
        for (lang in langs) {
            val langNode = loc.get(lang) ?: continue
            val resolved = langNode.get(key)?.asText()
            if (resolved != null) return resolved
        }
        return fallbackId
    }
}
