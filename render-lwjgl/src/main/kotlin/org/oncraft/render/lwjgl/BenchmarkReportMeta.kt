package org.oncraft.render.lwjgl

/**
 * Метаданные отчёта бенчмарка: то, без чего числа несравнимы.
 *
 * ## Зачем отдельно от [FrameBenchmark]
 *
 * Замер и описание условий — разные задачи. [FrameBenchmark] считает
 * перцентили и решает, когда остановиться; здесь только то, что
 * записывается рядом с числами, чтобы другой клиент (DX12, Rust) мог
 * положить свой отчёт рядом и его можно было сравнить.
 *
 * ## Почему поля необязательные
 *
 * Клиент может не знать часть условий: например, Rust-клиент не знает
 * `jdk`, а headless-прогон — разрешение окна. Неизвестное значение
 * остаётся `null`, и в отчёт попадает запись в `limitations`. Ноль
 * вместо неизвестного запрещён: он неотличим от честного измерения
 * и портит медианы при сравнении.
 *
 * @param client кто снял отчёт; значения из `render-config/benchmark-report-v1.json`
 * @param scene имя сцены из `tools/render_scenes`
 * @param seed сид сцены: разные сиды делают отчёты несравнимыми
 */
data class BenchmarkReportMeta(
    val client: String = "reference-lwjgl",
    val backend: String = "opengl33",
    val scene: String = "unknown",
    val seed: Long = 0L,
    val commit: String = "unknown",
    val gpu: String = "unknown",
    val driver: String? = null,
    val runtime: String = "jvm",
    val vsync: Boolean = false,
    val presentMode: String = "unknown",
    val warmupMs: Long = 0L,
    val clientWidth: Int? = null,
    val clientHeight: Int? = null,
    val renderWidth: Int? = null,
    val renderHeight: Int? = null,
    val resolvedQualityProfile: String? = null,
    val assetManifestHash: String? = null,
    val limitations: List<String> = emptyList(),
) {
    /**
     * Почему то или иное поле пустое.
     *
     * Собирается из фактических значений, а не задаётся руками: иначе
     * в отчёте появится «ограничений нет» при пустом `scene`.
     */
    fun resolvedLimitations(): List<String> {
        val out = limitations.toMutableList()
        if (scene == "unknown") out += "scene: имя сцены не передано, отчёт несравним"
        if (seed == 0L) out += "seed: сид не передан, отчёт несравним"
        if (commit == "unknown") out += "commit: SHA не передан"
        if (gpu == "unknown") out += "gpu: адаптер не определён"
        if (renderWidth == null || renderHeight == null) {
            out += "renderWidth/renderHeight: размер кадра неизвестен"
        }
        if (backend == "unknown") out += "backend: графический API не определён"
        return out
    }
}
