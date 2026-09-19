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

    fun scan(): List<QuestMeta> {
        if (!Files.exists(baseDir)) return emptyList()
        return Files.walk(baseDir, 1)
            .filter { it.isRegularFile() && it.extension == "qm" }
            .map { file: Path ->
                try {
                    val json = Files.readString(file)
                    val tree = mapper.readTree(json)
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
                        title = tree.get("title")?.asText() ?: id,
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
}
