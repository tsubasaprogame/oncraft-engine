package org.oncraft.primitive.ksp

import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.Dependencies
import com.google.devtools.ksp.processing.KSPLogger
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.processing.SymbolProcessor
import com.google.devtools.ksp.processing.SymbolProcessorEnvironment
import com.google.devtools.ksp.processing.SymbolProcessorProvider
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSAnnotation
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.validate

/**
 * ACTIVITY Фаза 1: собирает `@PrimitiveDoc` в `PrimitiveCatalog`.
 *
 * ## Что генерируется
 *
 * Файл `org/oncraft/primitive/GeneratedPrimitiveCatalog.kt`:
 * ```kotlin
 * object PrimitiveCatalog {
 *     val entries: List<PrimitiveEntry> = listOf(...)
 * }
 * ```
 *
 * Каталог **всегда генерируется**, даже когда аннотаций нет: пустой
 * список — валидное состояние. Иначе потребитель не скомпилируется
 * в модуле, где примитивов пока нет.
 *
 * ## Почему `Dependencies(aggregating = true)`
 *
 * Каталог собирается из **всех** файлов модуля. Если пометить его как
 * изолированный, инкрементальная сборка не перегенерирует каталог при
 * добавлении аннотации в другой файл — и в промт LLM попадёт старый список.
 */
class PrimitiveCatalogProcessor(
    private val codeGenerator: CodeGenerator,
    private val logger: KSPLogger,
) : SymbolProcessor {

    override fun process(resolver: Resolver): List<KSAnnotated> {
        val symbols = resolver.getSymbolsWithAnnotation(ANNOTATION_FQN)
            .filterIsInstance<KSFunctionDeclaration>()
            .toList()

        val deferred = symbols.filterNot { it.validate() }
        val valid = symbols.filter { it.validate() }

        // Каталог генерируется ОДИН раз за процесс, включая случай
        // «аннотаций нет»: иначе потребитель не скомпилируется в модуле
        // без примитивов, а KSP упадёт на повторном создании того же
        // файла (FileAlreadyExistsException — проверено).
        if (!generated) {
            val entries = valid.mapNotNull { fn ->
                val annotation = fn.annotations
                    .firstOrNull { it.shortName.asString() == "PrimitiveDoc" }
                    ?: return@mapNotNull null
                buildEntry(fn, annotation)
            }
            generate(entries)
            generated = true
        }

        return deferred
    }

    private var generated = false

    private fun buildEntry(
        fn: KSFunctionDeclaration,
        annotation: KSAnnotation,
    ): Entry? {
        val kind = annotation.stringArg("kind")
        val summary = annotation.stringArg("summary")
        if (kind.isNullOrBlank() || summary.isNullOrBlank()) {
            logger.warn(
                "@PrimitiveDoc on ${fn.simpleName.asString()} needs both kind and summary",
                fn,
            )
            return null
        }
        val params = annotation.stringListArg("params")
        return Entry(
            kind = kind,
            name = fn.simpleName.asString(),
            summary = summary,
            params = params,
        )
    }

    private fun generate(entries: List<Entry>) {
        val file = codeGenerator.createNewFile(
            dependencies = Dependencies(aggregating = true),
            packageName = "org.oncraft.primitive",
            fileName = "GeneratedPrimitiveCatalog",
        )
        file.bufferedWriter().use { w ->
            w.appendLine("// Сгенерировано PrimitiveCatalogProcessor — не редактировать вручную.")
            w.appendLine("package org.oncraft.primitive")
            w.appendLine()
            w.appendLine("object PrimitiveCatalog {")
            w.appendLine("    val entries: List<PrimitiveEntry> = listOf(")
            entries.forEach { e ->
                val params = e.params.joinToString(", ") { "\"${it.escape()}\"" }
                w.appendLine(
                    "        PrimitiveEntry(" +
                        "kind = \"${e.kind.escape()}\", " +
                        "name = \"${e.name.escape()}\", " +
                        "summary = \"${e.summary.escape()}\", " +
                        "params = listOf($params)),",
                )
            }
            w.appendLine("    )")
            w.appendLine("}")
        }
    }

    private data class Entry(
        val kind: String,
        val name: String,
        val summary: String,
        val params: List<String>,
    )

    private fun String.escape(): String =
        replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ")

    private fun KSAnnotation.stringArg(name: String): String? =
        arguments.firstOrNull { it.name?.asString() == name }?.value as? String

    private fun KSAnnotation.stringListArg(name: String): List<String> {
        val raw = arguments.firstOrNull { it.name?.asString() == name }?.value
        @Suppress("UNCHECKED_CAST")
        return (raw as? List<*>)?.mapNotNull { it as? String } ?: emptyList()
    }

    companion object {
        const val ANNOTATION_FQN = "org.oncraft.primitive.PrimitiveDoc"
    }
}

/**
 * Точка входа KSP — регистрируется через `META-INF/services`.
 */
class PrimitiveCatalogProcessorProvider : SymbolProcessorProvider {
    override fun create(environment: SymbolProcessorEnvironment): SymbolProcessor =
        PrimitiveCatalogProcessor(environment.codeGenerator, environment.logger)
}
