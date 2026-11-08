package org.oncraft.render.lwjgl

enum class SkyMode { PROCEDURAL, LAYERED, TEXTURE }

data class SkyOptions(
    val skyEnabled: Boolean = true,
    val brightness: Float = 1f,
    val saturation: Float = 1f,
    val mode: SkyMode = SkyMode.PROCEDURAL,
    val quality: SkyQuality = SkyQuality.HIGH,
    val profilePath: String? = null,
    val watchProfile: Boolean = false,
)

data class EarthRenderOptions(
    val preview: Boolean = false,
    val capture: String? = null,
    val sun: String = "day",
    val cloudQuality: CloudQuality = CloudQuality.BALANCED,
)

/** Pure parsing for optional local render-benchmark settings. */
object RenderOptions {
    fun fullHd(benchmark: Boolean, earthPreview: Boolean): Boolean = benchmark || earthPreview

    fun vsyncEnabled(raw: String?): Boolean = raw?.toBooleanStrict() ?: true

    fun p95LimitNanos(raw: String?): Long {
        if (raw == null) return Long.MAX_VALUE
        val milliseconds = raw.toDouble()
        require(milliseconds.isFinite() && milliseconds > 0) {
            "oncraft.render.maxP95Ms must be a positive finite number"
        }
        return (milliseconds * 1_000_000).toLong()
    }

    fun sky(property: (String) -> String?): SkyOptions = SkyOptions(
        skyEnabled = vsyncEnabled(property("oncraft.render.sky")),
        brightness = floatOption(property, "oncraft.render.skyBrightness", 1f, 0f..3f),
        saturation = floatOption(property, "oncraft.render.skySaturation", 1f, 0f..2f),
        mode = enumOption<SkyMode>(property("oncraft.render.skyMode"), SkyMode.PROCEDURAL),
        quality = enumOption<SkyQuality>(property("oncraft.render.skyQuality"), SkyQuality.HIGH),
        profilePath = property("oncraft.render.skyProfile")?.takeIf { it.isNotBlank() },
        watchProfile = property("oncraft.render.skyWatch")?.toBooleanStrict() ?: false,
    )

    fun earth(property: (String) -> String?): EarthRenderOptions {
        val sun = property("oncraft.render.earthSun")?.lowercase() ?: "day"
        require(sun in setOf("day", "terminator", "night")) { "Unknown Earth sun preset: $sun" }
        return EarthRenderOptions(
            preview = property("oncraft.render.earthPreview")?.toBooleanStrict() ?: false,
            capture = property("oncraft.render.earthCapture")?.takeIf { it.isNotBlank() },
            sun = sun,
            cloudQuality = CloudQuality.parse(property("oncraft.render.cloudQuality")),
        )
    }

    private inline fun <reified T : Enum<T>> enumOption(raw: String?, default: T): T =
        if (raw == null) default else enumValueOf<T>(raw.uppercase())

    private fun floatOption(
        property: (String) -> String?,
        name: String,
        default: Float,
        range: ClosedFloatingPointRange<Float>,
    ): Float {
        val raw = property(name) ?: return default
        val value = raw.toFloat()
        require(value.isFinite() && value in range) { "$name must be finite and within $range" }
        return value
    }
}
