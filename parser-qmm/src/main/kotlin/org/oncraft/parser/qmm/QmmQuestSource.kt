package org.oncraft.parser.qmm

import org.oncraft.core.errors.OnCraftError
import org.oncraft.core.errors.Result
import org.oncraft.quest.model.Quest
import org.oncraft.quest.model.QuestSource
import org.oncraft.quest.model.validation.QuestValidator
import java.nio.file.Path

/**
 * [QuestSource] implementation for loading .qmm files from a base directory.
 *
 * The no-arg [load] returns a failure — use [load] with a file name instead.
 */
class QmmQuestSource(
    private val baseDir: Path,
    private val language: String = "en",
    private val validator: QuestValidator = QuestValidator(),
    private val registeredActionIds: Set<String> = emptySet()
) : QuestSource {

    override val id: String = "qmm-file"

    override suspend fun load(): Result<Quest> =
        Result.Failure(
            OnCraftError.SourceError(
                "QmmQuestSource requires a file name; use load(fileName: String)"
            )
        )

    /**
     * Loads and validates a .qmm quest file from [baseDir].
     *
     * @param fileName file name relative to [baseDir] (e.g. "tutorial_01.qmm")
     * @param language language code for localization (default "en")
     * @return [Result.Success] with the parsed [Quest] if valid,
     *         or [Result.Failure] with [OnCraftError.ParseError] or [OnCraftError.ValidationError]
     */
    suspend fun load(fileName: String, language: String = this.language): Result<Quest> {
        val path = baseDir.resolve(fileName)
        return when (val r = QmmParser.parseFile(path, language)) {
            is Result.Success -> {
                val result = validator.validate(r.value, registeredActionIds)
                if (result.errors.isEmpty()) {
                    r
                } else {
                    Result.Failure(
                        OnCraftError.ValidationError(result.errors.joinToString("; "))
                    )
                }
            }
            is Result.Failure -> r
        }
    }
}
