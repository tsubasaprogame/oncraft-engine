package org.oncraft.render.lwjgl

import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

/**
 * Запись отчёта бенчмарка в JSON рядом с текстовым.
 *
 * ## Зачем второй формат
 *
 * Текстовый отчёт читается глазами и уже используется приёмкой. JSON нужен
 * для машинного сравнения: компаратор (`tools/render_benchmark.py`) требует
 * полей с фиксированными именами и отвергает отчёт с неполными метаданными.
 * Держать два формата рядом дешевле, чем переучивать приёмку.
 *
 * ## Почему ручная сборка, а не Jackson
 *
 * `:render-lwjgl` не зависит от Jackson и не должен: это внешний клиент,
 * и любая лишняя зависимость в нём видна в рантайме рендера. Полей немного,
 * экранирование нужно только для строк.
 *
 * ## Почему null вместо нуля
 *
 * Неизвестное значение остаётся `null`. Ноль в `gpuP95Ms` выглядел бы как
 * честный замер и испортил бы медиану при сравнении клиентов.
 */
object BenchmarkJsonWriter {

    const val RENDER_BENCHMARK_VERSION = 1

    /**
     * Записать JSON-компаньон рядом с текстовым отчётом.
     *
     * @param textReport путь текстового отчёта; JSON кладётся с тем же именем
     *   и расширением `.json`
     */
    fun write(
        textReport: Path,
        meta: BenchmarkReportMeta,
        stopReason: String,
        durationMs: Double,
        frames: Int,
        ships: Int,
        bodies: Int,
        frameP50Ms: Double?,
        frameP95Ms: Double?,
        frameP99Ms: Double?,
        renderedAverageFps: Double?,
        presentedAverageFps: Double?,
        gpuSamples: Int,
        gpuP50Ms: Double?,
        gpuP95Ms: Double?,
        stats: RenderFrameStats,
    ) {
        val target = jsonPathFor(textReport)
        Files.createDirectories(target.parent)
        Files.writeString(target, build(meta, stopReason, durationMs, frames, ships, bodies,
            frameP50Ms, frameP95Ms, frameP99Ms, renderedAverageFps, presentedAverageFps,
            gpuSamples, gpuP50Ms, gpuP95Ms, stats))
    }

    /** Путь JSON-компаньона для текстового отчёта. */
    fun jsonPathFor(textReport: Path): Path {
        val name = textReport.fileName.toString()
        val base = name.substringBeforeLast('.', name)
        return textReport.resolveSibling("$base.json")
    }

    /** Собрать JSON-текст. Вынесено отдельно, чтобы проверять без файлов. */
    fun build(
        meta: BenchmarkReportMeta,
        stopReason: String,
        durationMs: Double,
        frames: Int,
        ships: Int,
        bodies: Int,
        frameP50Ms: Double?,
        frameP95Ms: Double?,
        frameP99Ms: Double?,
        renderedAverageFps: Double?,
        presentedAverageFps: Double?,
        gpuSamples: Int,
        gpuP50Ms: Double?,
        gpuP95Ms: Double?,
        stats: RenderFrameStats,
    ): String {
        val fields = LinkedHashMap<String, String>()
        fields["renderBenchmarkVersion"] = RENDER_BENCHMARK_VERSION.toString()
        fields["client"] = quote(meta.client)
        fields["backend"] = meta.backend.takeIf { it != "unknown" }?.let(::quote) ?: "null"
        fields["scene"] = quote(meta.scene)
        fields["seed"] = meta.seed.toString()
        fields["commit"] = quote(meta.commit)
        fields["os"] = quote("${System.getProperty("os.name")} ${System.getProperty("os.version")}")
        fields["gpu"] = quote(meta.gpu)
        fields["driver"] = meta.driver?.let(::quote) ?: "null"
        fields["runtime"] = quote(meta.runtime)
        fields["resolvedQualityProfile"] = meta.resolvedQualityProfile?.let(::quote) ?: "null"
        fields["assetManifestHash"] = meta.assetManifestHash?.let(::quote) ?: "null"
        fields["clientWidth"] = meta.clientWidth?.toString() ?: "null"
        fields["clientHeight"] = meta.clientHeight?.toString() ?: "null"
        fields["renderWidth"] = meta.renderWidth?.toString() ?: "null"
        fields["renderHeight"] = meta.renderHeight?.toString() ?: "null"
        fields["vsync"] = meta.vsync.toString()
        fields["presentMode"] = quote(meta.presentMode)
        fields["warmupMs"] = meta.warmupMs.toString()
        fields["durationMs"] = number(durationMs)!!
        fields["frames"] = frames.toString()
        fields["stopReason"] = quote(stopReason)
        fields["renderedAverageFps"] = number(renderedAverageFps) ?: "null"
        fields["presentedAverageFps"] = number(presentedAverageFps) ?: "null"
        fields["frameP50Ms"] = number(frameP50Ms) ?: "null"
        fields["frameP95Ms"] = number(frameP95Ms) ?: "null"
        fields["frameP99Ms"] = number(frameP99Ms) ?: "null"
        fields["gpuSamples"] = gpuSamples.toString()
        fields["gpuP50Ms"] = number(gpuP50Ms) ?: "null"
        fields["gpuP95Ms"] = number(gpuP95Ms) ?: "null"
        fields["drawCalls"] = stats.drawSubmissions.toString()
        fields["submittedInstances"] = stats.candidates.toString()
        fields["visibleInstances"] = stats.drawnInstances.toString()
        // Инвариант конвейера: вход = видимые + отсечённые. Клиент не считает
        // отсечённые отдельно, поэтому честнее не выдумывать, а не писать вовсе.
        fields["ships"] = ships.toString()
        fields["bodies"] = bodies.toString()
        fields["limitations"] = meta.resolvedLimitations()
            .joinToString(", ", prefix = "[", postfix = "]") { quote(it) }

        return buildString {
            appendLine("{")
            val entries = fields.entries.toList()
            entries.forEachIndexed { index, (key, value) ->
                append("  \"").append(key).append("\": ").append(value)
                if (index != entries.lastIndex) append(',')
                appendLine()
            }
            appendLine("}")
        }
    }

    private fun number(value: Double?): String? =
        value?.let { String.format(Locale.ROOT, "%.3f", it) }

    private fun quote(value: String): String = buildString {
        append('"')
        for (ch in value) {
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (ch < ' ') append("\\u%04x".format(ch.code)) else append(ch)
            }
        }
        append('"')
    }
}
