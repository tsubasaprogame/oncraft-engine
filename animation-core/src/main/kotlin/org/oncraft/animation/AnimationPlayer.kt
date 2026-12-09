package org.oncraft.animation

/**
 * Deterministic playback state for one clip. Time advances only through [advance] and [seek];
 * no wall clock or global RNG is involved.
 */
class AnimationPlayer(
    val skeleton: Skeleton,
    val clip: AnimationClip,
    speed: Float = 1f,
    var loop: Boolean = true,
    startTimeSeconds: Float = 0f,
) {
    var speed: Float = speed
        set(value) {
            validateSpeed(value)
            field = value
        }

    var timeSeconds: Float = 0f
        private set

    init {
        clip.validateFor(skeleton)
        validateSpeed(this.speed)
        timeSeconds = resolveTime(startTimeSeconds)
    }

    val mode: SamplingMode
        get() = if (loop) SamplingMode.LOOP else SamplingMode.CLAMP

    /** True when non-looping playback has reached the end of the clip. */
    val isFinished: Boolean
        get() = !loop && timeSeconds >= clip.durationSeconds

    fun advance(deltaSeconds: Float) {
        if (!deltaSeconds.isFinite() || deltaSeconds < 0f) {
            throw AnimationException(
                "Animation advance delta must be finite and >= 0, got $deltaSeconds",
            )
        }
        val next = timeSeconds + deltaSeconds * speed
        if (!next.isFinite()) {
            throw AnimationException("Animation advance produced a non-finite time")
        }
        timeSeconds = resolveTime(next)
    }

    /** Sets absolute local time. Looping players wrap; non-looping players clamp. */
    fun seek(timeSeconds: Float) {
        this.timeSeconds = resolveTime(timeSeconds)
    }

    fun reset() {
        timeSeconds = 0f
    }

    fun evaluateLocal(): List<Transform> = clip.sampleLocal(skeleton, timeSeconds, mode)

    fun evaluate(): Pose = clip.samplePose(skeleton, timeSeconds, mode)

    private fun resolveTime(value: Float): Float {
        if (!value.isFinite()) {
            throw AnimationException("Animation player time must be finite, got $value")
        }
        return when (mode) {
            SamplingMode.CLAMP -> value.coerceIn(0f, clip.durationSeconds)
            SamplingMode.LOOP -> {
                var wrapped = value % clip.durationSeconds
                if (wrapped < 0f) {
                    wrapped += clip.durationSeconds
                }
                if (wrapped >= clip.durationSeconds) 0f else wrapped
            }
        }
    }

    private fun validateSpeed(value: Float) {
        if (!value.isFinite() || value < 0f) {
            throw AnimationException(
                "Animation player speed must be finite and >= 0, got $value",
            )
        }
    }
}
