package org.oncraft.app.source

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.parser.qm.QmParser
import org.oncraft.parser.qmm.QmmParser
import org.oncraft.quest.model.Quest
import org.oncraft.quest.model.QuestSource
import org.oncraft.quest.model.validation.QuestValidator
import org.oncraft.ui.cli.LoadableQuestSource
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * FileQuestSource — реализация QuestSource для загрузки квестов из файлов.
 *
 * Обоснование: FileQuestSource находится в :app, а не в :quest-model,
 * потому что он зависит от :parser-qm и :parser-qmm.
 * Тащить зависимости парсеров в :quest-model нельзя — это нарушит
 * принцип зависимости от абстракций и создаст циклическую зависимость.
 * :app — композиционный корень, где уместно собирать все зависимости.
 */
class FileQuestSource(
    private val baseDir: Path,
    private val language: String = "en",
    private val validator: QuestValidator = QuestValidator(),
    private val registeredActionIds: Set<String> = emptySet()
) : QuestSource, LoadableQuestSource {

    private companion object {
        val log = LoggerFactory.getLogger(FileQuestSource::class.java)
    }

    override val id: String = "file"

    override suspend fun load(): Result<Quest> =
        Result.Failure(
            OnCraftError.SourceError("Use load(fileName: String)")
        )

    /**
     * Loads a quest file by name, auto-detecting format (.qm / .qmm).
     *
     * @param fileName file name relative to [baseDir]
     * @return [Result.Success] with parsed [Quest] if valid,
     *         or [Result.Failure] with [OnCraftError.ParseError], [OnCraftError.ValidationError],
     *         or [OnCraftError.SourceError]
     */
    override suspend fun load(fileName: String): Result<Quest> {
        val path = baseDir.resolve(fileName)
        if (!Files.exists(path)) {
            return Result.Failure(
                OnCraftError.SourceError("File not found: $path")
            )
        }

        val ext = fileName.substringAfterLast('.', "").lowercase()
        val parsed = when (ext) {
            "qm" -> QmParser.parseFile(path)
            "qmm" -> QmmParser.parseFile(path, language)
            else -> Result.Failure(
                OnCraftError.ParseError("Unknown extension: .$ext")
            )
        }

        return when (parsed) {
            is Result.Success -> {
                val result = validator.validate(parsed.value, registeredActionIds)
                if (result.errors.isNotEmpty()) {
                    Result.Failure(
                        OnCraftError.ValidationError(result.errors.joinToString("; "))
                    )
                } else {
                    // Log warnings via slf4j
                    for (warning in result.warnings) {
                        log.warn("Quest validation warning: $warning")
                    }
                    parsed
                }
            }
            is Result.Failure -> parsed
        }
    }
}
