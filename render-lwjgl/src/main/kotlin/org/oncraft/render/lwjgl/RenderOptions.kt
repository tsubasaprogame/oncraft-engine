package org.oncraft.render.lwjgl

data class StarfieldOptions(
    val starsEnabled: Boolean = true,
    val skyEnabled: Boolean = true,
    val brightness: Float = 1f,
    val saturation: Float = 1f,
    val glow: Float = 0.35f,
    val parallaxGain: Float = 0.05f,
)

/** Pure parsing for optional local render-benchmark settings. */
object RenderOptions {
    fun vsyncEnabled(raw: String?): Boolean = raw?.toBooleanStrict() ?: true

    fun p95LimitNanos(raw: String?): Long {
        if (raw == null) return Long.MAX_VALUE
        val milliseconds = raw.toDouble()
        require(milliseconds.isFinite() && milliseconds > 0) {
            "oncraft.render.maxP95Ms must be a positive finite number"
        }
        return (milliseconds * 1_000_000).toLong()
    }

    fun starfield(property: (String) -> String?): StarfieldOptions = StarfieldOptions(
        starsEnabled = vsyncEnabled(property("oncraft.render.stars")),
        skyEnabled = vsyncEnabled(property("oncraft.render.sky")),
        brightness = floatOption(property, "oncraft.render.starBrightness", 1f, 0f..3f),
        saturation = floatOption(property, "oncraft.render.starSaturation", 1f, 0f..2f),
        glow = floatOption(property, "oncraft.render.starGlow", 0.35f, 0f..1f),
        parallaxGain = floatOption(property, "oncraft.render.starParallax", 0.05f, 0f..100f),
    )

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
