package org.oncraft.render.lwjgl

enum class CloudQuality(val steps: Int, val framebufferScale: Float) {
    LIGHT(24, 0.45f),
    BALANCED(48, 0.60f),
    DETAIL(72, 0.80f),
    ;

    companion object {
        fun parse(raw: String?): CloudQuality = when (raw?.lowercase()) {
            null -> BALANCED
            "light" -> LIGHT
            "balanced" -> BALANCED
            "detail" -> DETAIL
            else -> throw IllegalArgumentException("Unknown cloud quality: $raw")
        }
    }
}
