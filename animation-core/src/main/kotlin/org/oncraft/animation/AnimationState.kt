package org.oncraft.animation

/**
 * One node of an [AnimationStateMachine] graph.
 *
 * [loop] selects [SamplingMode.LOOP] or [SamplingMode.CLAMP] for this state's clip. [speed]
 * multiplies the incoming update delta and must be finite and non-negative. [startTimeSeconds] is
 * the local clip time used when the state is entered; looping states wrap it into the clip and
 * clamped states clamp it, exactly like [AnimationPlayer.seek].
 */
data class AnimationState(
    val name: String,
    val clip: AnimationClip,
    val loop: Boolean = true,
    val speed: Float = 1f,
    val startTimeSeconds: Float = 0f,
) {
    init {
        if (name.isBlank()) {
            throw AnimationException("Animation state name must not be blank")
        }
        if (!speed.isFinite() || speed < 0f) {
            throw AnimationException(
                "Animation state '$name' speed must be finite and >= 0, got $speed",
            )
        }
        if (!startTimeSeconds.isFinite() || startTimeSeconds < 0f) {
            throw AnimationException(
                "Animation state '$name' start time must be finite and >= 0, got $startTimeSeconds",
            )
        }
    }

    val samplingMode: SamplingMode
        get() = if (loop) SamplingMode.LOOP else SamplingMode.CLAMP
}
