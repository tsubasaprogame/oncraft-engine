package org.oncraft.render.lwjgl

/** Deterministic three-target weather clock ported from RealisticCloudResources.js. */
class WeatherKeyframes {
    var blend: Float = 0f
        private set
    var currentIndex: Int = 0
        private set
    var nextIndex: Int = 0
        private set
    var bakeIndex: Int = 1
        private set
    var pending: Boolean = true
        private set
    var bakeTime: Float = WEATHER_STEP
        private set
    private var timeA = 0f
    private var timeB = 0f
    private var shown = 0f
    private var previous = 0f
    private var face = 0

    fun reset(time: Float) {
        currentIndex = 0
        nextIndex = 0
        timeA = time
        timeB = time
        shown = time
        previous = time
        blend = 0f
        queue()
    }

    fun nextFace(time: Float, faceCount: Int = 6): Int? {
        require(faceCount > 0) { "faceCount must be positive" }
        if (time < previous) reset(time)
        if (!pending) return null
        val result = face
        face++
        if (face >= faceCount) {
            face = 0
            pending = false
        }
        return result
    }

    fun advance(time: Float) {
        if (time < previous) {
            reset(time)
            return
        }
        val delta = (time - previous).coerceAtLeast(0f)
        previous = time
        val behind = time - shown > delta
        shown = minOf(shown + delta * if (behind) 1.5f else 1f, time, timeB)
        if (shown >= timeB && !pending) {
            currentIndex = nextIndex
            timeA = timeB
            nextIndex = bakeIndex
            timeB = bakeTime
            queue()
        }
        val span = timeB - timeA
        blend = if (span > 0f) ((shown - timeA) / span).coerceIn(0f, 1f) else 0f
    }

    private fun queue() {
        bakeIndex = listOf(0, 1, 2).first { it != currentIndex && it != nextIndex }
        bakeTime = timeB + WEATHER_STEP
        pending = true
        face = 0
    }

    companion object {
        const val WEATHER_STEP = 0.004f
    }
}
