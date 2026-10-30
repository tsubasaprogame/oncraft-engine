package org.oncraft.render.lwjgl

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
}
