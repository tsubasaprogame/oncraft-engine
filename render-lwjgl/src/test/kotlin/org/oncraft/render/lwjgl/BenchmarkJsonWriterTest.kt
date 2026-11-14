package org.oncraft.render.lwjgl

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * JSON-компаньон отчёта бенчмарка.
 *
 * ## Что здесь проверяется
 *
 * Не «правильно ли рисуется», а **не врёт ли отчёт**. Компаратор сравнивает
 * клиентов по этим полям, поэтому каждая ошибка здесь — это либо ложное
 * «быстрее», либо отказ сравнивать корректные данные.
 *
 * Главное требование: недоступная метрика остаётся `null`, а не превращается
 * в ноль. Ноль в `gpuP95Ms` выглядит как честный замер и портит медиану.
 */
class BenchmarkJsonWriterTest {

    @TempDir
    lateinit var temp: Path

    private fun meta(scene: String = "typical-30", seed: Long = 20261113) = BenchmarkReportMeta(
        scene = scene,
        seed = seed,
        commit = "9eb73d72",
        gpu = "AMD Radeon RX 9070 XT",
        driver = "32.0.32015.7029",
        vsync = false,
        presentMode = "immediate",
        warmupMs = 10_000,
        renderWidth = 1920,
        renderHeight = 1080,
    )

    @Test
    fun `json companion is written next to the text report`() {
        val text = temp.resolve("frame.txt")

        BenchmarkJsonWriter.write(
            textReport = text,
            meta = meta(),
            stopReason = "DURATION",
            durationMs = 60_000.0,
            frames = 3_600,
            ships = 30,
            bodies = 4,
            frameP50Ms = 6.0,
            frameP95Ms = 7.2,
            frameP99Ms = 9.0,
            renderedAverageFps = 164.0,
            presentedAverageFps = 160.0,
            gpuSamples = 0,
            gpuP50Ms = null,
            gpuP95Ms = null,
            stats = RenderFrameStats(candidates = 30, drawnInstances = 28, drawSubmissions = 5),
        )

        val json = BenchmarkJsonWriter.jsonPathFor(text)
        assertEquals(temp.resolve("frame.json"), json)
        assertTrue(Files.exists(json), "JSON-компаньон должен лежать рядом с текстовым отчётом")
    }

    @Test
    fun `unavailable gpu metrics stay null and are not zero`() {
        val body = BenchmarkJsonWriter.build(
            meta = meta(),
            stopReason = "DURATION",
            durationMs = 1_000.0,
            frames = 100,
            ships = 30,
            bodies = 4,
            frameP50Ms = 6.0,
            frameP95Ms = 7.0,
            frameP99Ms = 8.0,
            renderedAverageFps = 100.0,
            presentedAverageFps = 100.0,
            gpuSamples = 0,
            gpuP50Ms = null,
            gpuP95Ms = null,
            stats = RenderFrameStats(),
        )

        assertTrue(body.contains("\"gpuP95Ms\": null"), body)
        assertTrue(body.contains("\"gpuSamples\": 0"), body)
    }

    @Test
    fun `null metrics produce a limitation entry`() {
        val meta = BenchmarkReportMeta() // всё неизвестно
        val limitations = meta.resolvedLimitations()

        assertTrue(limitations.any { it.contains("scene") }, limitations.toString())
        assertTrue(limitations.any { it.contains("seed") }, limitations.toString())
        assertTrue(limitations.any { it.contains("renderWidth") }, limitations.toString())
    }

    @Test
    fun `known metadata produces no limitation entries`() {
        val limitations = meta().resolvedLimitations()

        assertTrue(limitations.isEmpty(), "известные условия не должны давать записей: $limitations")
    }

    @Test
    fun `json is syntactically parseable by a naive brace and quote balance`() {
        val body = BenchmarkJsonWriter.build(
            meta = meta(),
            stopReason = "DURATION",
            durationMs = 60_000.0,
            frames = 10,
            ships = 1,
            bodies = 1,
            frameP50Ms = 1.0,
            frameP95Ms = 2.0,
            frameP99Ms = 3.0,
            renderedAverageFps = 60.0,
            presentedAverageFps = 60.0,
            gpuSamples = 1,
            gpuP50Ms = 1.0,
            gpuP95Ms = 2.0,
            stats = RenderFrameStats(),
        )

        assertEquals(body.count { it == '{' }, body.count { it == '}' }, body)
        assertEquals(body.count { it == '[' }, body.count { it == ']' }, body)
        assertFalse(body.contains("NaN"), "NaN — не валидный JSON: $body")
        assertFalse(body.contains("Infinity"), "Infinity — не валидный JSON: $body")
    }

    @Test
    fun `quotes in strings are escaped`() {
        val meta = meta().copy(gpu = "AMD \"Radeon\" XT")
        val body = BenchmarkJsonWriter.build(
            meta = meta,
            stopReason = "DURATION",
            durationMs = 1.0,
            frames = 1,
            ships = 1,
            bodies = 1,
            frameP50Ms = 1.0,
            frameP95Ms = 1.0,
            frameP99Ms = 1.0,
            renderedAverageFps = 1.0,
            presentedAverageFps = 1.0,
            gpuSamples = 0,
            gpuP50Ms = null,
            gpuP95Ms = null,
            stats = RenderFrameStats(),
        )

        assertTrue(body.contains("AMD \\\"Radeon\\\" XT"), body)
    }

    @Test
    fun `text report format is unchanged when json is written`() {
        // Приёмка читает текстовый формат: добавление JSON-компаньона
        // не должно менять ни одного ключа в нём.
        val report = temp.resolve("frame-both.txt")
        val benchmark = FrameBenchmark(report, durationNanos = 500_000_000L, meta = meta())
        repeat(61) { frame -> benchmark.record(frame * 10_000_000L, ships = 30, bodies = 4) }

        val text = Files.readString(report)
        assertTrue(text.contains("TC-PERF-002"), text)
        assertTrue(text.contains("averageFps=100.000"), text)
        assertTrue(text.contains("p95FrameMs=10.000"), text)
        assertTrue(Files.exists(BenchmarkJsonWriter.jsonPathFor(report)))
    }

    @Test
    fun `json percentiles are null when no frame was measured`() {
        // Отчёт без кадров не должен выдавать нулевые перцентили:
        // ноль выглядит как настоящий замер и портит сравнение.
        val body = BenchmarkJsonWriter.build(
            meta = meta(),
            stopReason = "WINDOW_CLOSED",
            durationMs = 1.0,
            frames = 0,
            ships = 0,
            bodies = 0,
            frameP50Ms = null,
            frameP95Ms = null,
            frameP99Ms = null,
            renderedAverageFps = null,
            presentedAverageFps = null,
            gpuSamples = 0,
            gpuP50Ms = null,
            gpuP95Ms = null,
            stats = RenderFrameStats(),
        )

        assertTrue(body.contains("\"frameP95Ms\": null"), body)
        assertTrue(body.contains("\"renderedAverageFps\": null"), body)
    }

    @Test
    fun `control characters and backslashes are escaped`() {
        // В имени сцены и GPU может оказаться что угодно: отчёт обязан
        // остаться валидным JSON, иначе компаратор упадёт на разборе.
        val meta = meta().copy(gpu = "line\nbreak\ttab\\slash\u0001ctrl")
        val body = BenchmarkJsonWriter.build(
            meta = meta,
            stopReason = "DURATION",
            durationMs = 1.0,
            frames = 1,
            ships = 1,
            bodies = 1,
            frameP50Ms = 1.0,
            frameP95Ms = 1.0,
            frameP99Ms = 1.0,
            renderedAverageFps = 1.0,
            presentedAverageFps = 1.0,
            gpuSamples = 0,
            gpuP50Ms = null,
            gpuP95Ms = null,
            stats = RenderFrameStats(),
        )

        assertTrue(body.contains("line\\nbreak"), body)
        assertTrue(body.contains("\\ttab"), body)
        assertTrue(body.contains("\\\\slash"), body)
        assertTrue(body.contains("\\u0001ctrl"), body)
    }

    @Test
    fun `unknown backend is written as null not as a guessed value`() {
        // Угадывать API нельзя: неверный backend делает отчёт несравнимым
        // с самим собой после обновления клиента.
        val body = BenchmarkJsonWriter.build(
            meta = meta().copy(backend = "unknown"),
            stopReason = "DURATION",
            durationMs = 1.0,
            frames = 1,
            ships = 1,
            bodies = 1,
            frameP50Ms = 1.0,
            frameP95Ms = 1.0,
            frameP99Ms = 1.0,
            renderedAverageFps = 1.0,
            presentedAverageFps = 1.0,
            gpuSamples = 0,
            gpuP50Ms = null,
            gpuP95Ms = null,
            stats = RenderFrameStats(),
        )

        assertTrue(body.contains("\"backend\": null"), body)
        assertTrue(body.contains("backend"), body)
    }

    @Test
    fun `optional driver and quality fields fall back to null`() {
        val meta = meta().copy(driver = null, resolvedQualityProfile = null, assetManifestHash = null)
        val body = BenchmarkJsonWriter.build(
            meta = meta,
            stopReason = "DURATION",
            durationMs = 1.0,
            frames = 1,
            ships = 1,
            bodies = 1,
            frameP50Ms = 1.0,
            frameP95Ms = 1.0,
            frameP99Ms = 1.0,
            renderedAverageFps = 1.0,
            presentedAverageFps = 1.0,
            gpuSamples = 0,
            gpuP50Ms = null,
            gpuP95Ms = null,
            stats = RenderFrameStats(),
        )

        assertTrue(body.contains("\"driver\": null"), body)
        assertTrue(body.contains("\"resolvedQualityProfile\": null"), body)
        assertTrue(body.contains("\"assetManifestHash\": null"), body)
    }

    @Test
    fun `every field from the schema is present in the report`() {
        // Компаратор отвергает отчёт с пропущенным обязательным полем,
        // поэтому их наличие проверяется списком, а не выборочно.
        val body = BenchmarkJsonWriter.build(
            meta = meta(),
            stopReason = "DURATION",
            durationMs = 1.0,
            frames = 1,
            ships = 1,
            bodies = 1,
            frameP50Ms = 1.0,
            frameP95Ms = 2.0,
            frameP99Ms = 3.0,
            renderedAverageFps = 60.0,
            presentedAverageFps = 60.0,
            gpuSamples = 1,
            gpuP50Ms = 1.0,
            gpuP95Ms = 2.0,
            stats = RenderFrameStats(candidates = 10, drawnInstances = 8, drawSubmissions = 3),
        )

        val required = listOf(
            "renderBenchmarkVersion", "client", "scene", "seed", "commit", "os", "gpu",
            "runtime", "vsync", "presentMode", "warmupMs", "durationMs", "frames",
            "stopReason", "renderedAverageFps", "presentedAverageFps", "frameP50Ms",
            "frameP95Ms", "frameP99Ms", "gpuSamples", "gpuP50Ms", "gpuP95Ms",
            "drawCalls", "submittedInstances", "visibleInstances", "limitations",
        )
        required.forEach { field ->
            assertTrue(body.contains("\"$field\""), "в отчёте нет поля $field:\n$body")
        }
    }

    @Test
    fun `json companion can be disabled for the plain acceptance run`() {
        val report = temp.resolve("frame-textonly.txt")
        val benchmark = FrameBenchmark(
            report,
            durationNanos = 500_000_000L,
            meta = meta(),
            writeJson = false,
        )
        repeat(61) { frame -> benchmark.record(frame * 10_000_000L, ships = 4, bodies = 2) }

        assertTrue(Files.exists(report))
        assertFalse(
            Files.exists(BenchmarkJsonWriter.jsonPathFor(report)),
            "при writeJson=false JSON не создаётся",
        )
    }
}
