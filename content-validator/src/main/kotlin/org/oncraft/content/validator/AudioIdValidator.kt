package org.oncraft.content.validator

import java.nio.file.Files
import java.nio.file.Path
import java.util.stream.Collectors
import kotlin.io.path.extension
import kotlin.io.path.isRegularFile
import kotlin.io.path.readText

/** Проверяет ссылки на аудиофайлы, не связывая валидатор контента с аудиодвижком. */
object AudioIdValidator {
    data class AudioRef(
        val source: String,
        val field: String,
        val id: String,
    )

    private val audioId = Regex(
        pattern = """audio/(?:ui|combat|music|planets)/[A-Za-z0-9_./-]+\.(?:wav|mp3|ogg|flac)""",
        option = RegexOption.IGNORE_CASE,
    )

    fun validate(refs: List<AudioRef>, availableIds: Set<String>): List<ValidationIssue> {
        if (refs.isEmpty()) return emptyList()
        if (availableIds.isEmpty()) {
            return refs.map { ref ->
                ValidationIssue(
                    severity = Severity.WARNING,
                    source = ref.source,
                    field = ref.field,
                    value = ref.id,
                    message = "Не удалось проверить аудио-ID '${ref.id}': каталог ресурсов пуст",
                )
            }
        }

        return refs.filterNot { it.id in availableIds }.map { ref ->
            ValidationIssue(
                severity = Severity.ERROR,
                source = ref.source,
                field = ref.field,
                value = ref.id,
                message = "Аудиофайл не найден: '${ref.id}'",
            )
        }
    }

    /** Сканирует вложенные JSON-значения и сопоставляет их с файлами в assetsRoot. */
    fun validateContent(contentRoot: Path, assetsRoot: Path): List<ValidationIssue> {
        val availableIds = regularFiles(assetsRoot)
            .map { assetsRoot.relativize(it).toString().replace('\\', '/') }
            .toSet()
        val refs = regularFiles(contentRoot)
            .filter { it.extension.equals("json", ignoreCase = true) }
            .flatMap { file ->
                val source = contentRoot.relativize(file).toString().replace('\\', '/')
                audioId.findAll(file.readText())
                    .map { match -> AudioRef(source = source, field = "audio", id = match.value) }
                    .toList()
            }
        return validate(refs, availableIds)
    }

    private fun regularFiles(root: Path): List<Path> {
        if (!Files.isDirectory(root)) return emptyList()
        return Files.walk(root).use { paths ->
            paths.filter { it.isRegularFile() }
                .sorted(Comparator.comparing { root.relativize(it).toString() })
                .collect(Collectors.toList())
        }
    }
}
